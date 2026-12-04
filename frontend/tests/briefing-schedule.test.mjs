import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import ts from "typescript";
import { URL } from "node:url";
import { setImmediate } from "node:timers/promises";
const source = readFileSync(new URL("../src/components/BriefingScheduleControls.tsx", import.meta.url), "utf8");
const compiled = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, target: ts.ScriptTarget.ES2022 } }).outputText;
const saved = { configured:true, available:true, enabled:true, weekday:4, time:"09:00", emailEnabled:false, nextRunAt:"2031-01-16T00:00:00Z", lastRun:null, mode:"SUBSCRIPTION", trialUsed:false };
function harness(write, initial=saved) {
  const states=[], refs=[], calls=[]; let cursor=0, refCursor=0, effect;
  const react={ useState(initial) {const i=cursor++;if(!(i in states))states[i]=initial;return [states[i],v=>{states[i]=typeof v === "function"?v(states[i]):v;}];},useRef(initial){return refs[refCursor++]??={current:initial};},useCallback(fn){return fn;},useEffect(fn){effect??=fn;} };
  const jsx=(type,props)=>({type,props});const module={exports:{}};
  new Function("require","module","exports","setInterval","clearInterval",compiled)(name=>name==="react"?react:name==="react/jsx-runtime"?{jsx,jsxs:jsx}:name.endsWith("/api")?{apiFetch:async(path,init={})=>{calls.push({path,init});return init.method==="PUT"?write(JSON.parse(init.body)):path.endsWith("briefing-email")?{email:"qa@example.test",verified:true,available:true}:initial;}}:{briefingDateLabel:v=>v},module,module.exports,()=>1,()=>{});
  const render=()=>{cursor=0;refCursor=0;return module.exports.BriefingScheduleControls({onFailure:()=>{}});};
  render(); return {render,calls,start:()=>effect()};
}
function nodes(node,predicate) {if(!node||typeof node!=="object")return [];if(Array.isArray(node))return node.flatMap(n=>nodes(n,predicate));return [...(predicate(node)?[node]:[]),...nodes(node.props?.children,predicate)];}
function control(h,type,predicate=()=>true){return nodes(h.render(),n=>n.type===type&&predicate(n.props))[0];}
test("weekday selection remains a single radio group and save writes one weekday without a date",async()=>{
 const h=harness(async body=>({...saved,...body}));h.start();await setImmediate();
 assert.equal(nodes(h.render(),n=>n.type==="input"&&n.props.type==="radio").length,7);
 control(h,"input",p=>p.value===2).props.onChange();await control(h,"form").props.onSubmit({preventDefault(){}});await setImmediate();
 const body=JSON.parse(h.calls.at(-1).init.body);assert.deepEqual(body,{enabled:true,weekday:2,time:"09:00",emailEnabled:false});
 assert.equal(nodes(h.render(),n=>n.type==="input"&&n.props.type==="datetime-local").length,0);
});
test("pause uses saved settings while preserving an unsaved weekday draft",async()=>{
 const h=harness(async body=>({...saved,...body,nextRunAt:null}));h.start();await setImmediate();control(h,"input",p=>p.value===2).props.onChange();
 await control(h,"button",p=>p.className==="briefing-pause").props.onClick();await setImmediate();
 assert.equal(JSON.parse(h.calls.at(-1).init.body).weekday,4);assert.equal(control(h,"input",p=>p.value===2).props.checked,true);
});
test("failed write preserves draft and never automatically retries the mutation",async()=>{
 const h=harness(async()=>{throw new Error("offline");});h.start();await setImmediate();control(h,"input",p=>p.value===7).props.onChange();
 control(h,"form").props.onSubmit({preventDefault(){}});await setImmediate();
 assert.equal(control(h,"input",p=>p.value===7).props.checked,true);assert.equal(h.calls.filter(c=>c.init.method==="PUT").length,1);
 assert.equal(nodes(h.render(),n=>n.props?.role==="alert").length,1);
});
test("double submission sends only one write and locks inputs until completion",async()=>{
 let release;const wait=new Promise(resolve=>release=resolve);const h=harness(()=>wait);h.start();await setImmediate();
 const form=control(h,"form");form.props.onSubmit({preventDefault(){}});form.props.onSubmit({preventDefault(){}});
 assert.equal(h.calls.filter(c=>c.init.method==="PUT").length,1);assert.equal(control(h,"fieldset").props.disabled,true);
 release(saved);await setImmediate();assert.equal(control(h,"fieldset").props.disabled,false);
});

test("unused free trial keeps the single schedule and uses one-time email consent",async()=>{
 const h=harness(async body=>({...saved,...body}),{...saved,mode:"TRIAL",configured:false});h.start();await setImmediate();
 assert.equal(nodes(h.render(),n=>n.type==="form").length,1);
 const text=JSON.stringify(h.render());assert.match(text,/체험 예약/);assert.match(text,/이번 브리핑 PDF/);assert.doesNotMatch(text,/매주 생성된/);
});
test("consumed trial never offers another schedule write and keeps report guidance",async()=>{
 const h=harness(async()=>{throw new Error("must not write");},{...saved,mode:"TRIAL",trialUsed:true,enabled:false,nextRunAt:null});h.start();await setImmediate();
 assert.equal(nodes(h.render(),n=>n.type==="form").length,0);
 assert.equal(nodes(h.render(),n=>n.type==="input").length,0);
 assert.match(JSON.stringify(h.render()),/보고서와 PDF는 계속 열람/);
 assert.equal(h.calls.filter(c=>c.init.method==="PUT").length,0);
});

test("hour and half-hour selections save 23:30 without changing the weekday",async()=>{
 const h=harness(async body=>({...saved,...body}));h.start();await setImmediate();
 const minutes=control(h,"select",p=>p["aria-label"]==="브리핑 분");
 assert.deepEqual(nodes(minutes,n=>n.type==="option").map(n=>n.props.value),["00","30"]);
 control(h,"select",p=>p["aria-label"]==="브리핑 시").props.onChange({target:{value:"23"}});
 control(h,"select",p=>p["aria-label"]==="브리핑 분").props.onChange({target:{value:"30"}});
 control(h,"form").props.onSubmit({preventDefault(){}});await setImmediate();
 assert.deepEqual(JSON.parse(h.calls.at(-1).init.body),{enabled:true,weekday:4,time:"23:30",emailEnabled:false});
});
test("a legacy minute remains visible but cannot be reselected, and pause preserves it",async()=>{
 const legacy={...saved,time:"09:15"};const h=harness(async body=>({...legacy,...body,nextRunAt:null}),legacy);h.start();await setImmediate();
 const minutes=control(h,"select",p=>p["aria-label"]==="브리핑 분");assert.equal(minutes.props.value,"15");
 assert.equal(nodes(minutes,n=>n.type==="option"&&n.props.value==="15")[0].props.disabled,true);
 control(h,"button",p=>p.className==="briefing-pause").props.onClick();await setImmediate();
 assert.equal(JSON.parse(h.calls.at(-1).init.body).time,"09:15");
});
