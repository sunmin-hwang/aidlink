package io.aidlink.policy.link;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.sql.*;
import java.time.*;
import java.util.*;

@Service @Profile("postgres")
public class PolicyLinkDiscoveryService {
    private final JdbcTemplate jdbc;private final PolicyLinkService links;private final OfficialLinkExplorer explorer;
    private final ObjectMapper mapper;private final TransactionTemplate tx;
    public PolicyLinkDiscoveryService(JdbcTemplate jdbc,PolicyLinkService links,OfficialLinkExplorer explorer,ObjectMapper mapper,PlatformTransactionManager manager){
        this.jdbc=jdbc;this.links=links;this.explorer=explorer;this.mapper=mapper;this.tx=new TransactionTemplate(manager);
    }
    public record Run(UUID id,long policyId,String status,Instant startedAt,Instant finishedAt,Instant nextAttemptAt,
                      int requestCount,boolean limited,String message) { }
    public record Candidate(UUID id,UUID runId,String url,String discoveredFrom,String anchorText,int score,
                            String checkStatus,Instant checkedAt,String finalUrl,Integer httpStatus,String reason,
                            String title,String excerpt,String bodyHash,String reviewStatus,String reviewedBy,String reviewEvidence) { }
    public record History(List<Run> runs,List<Candidate> candidates) { }
    private record Policy(long id,String name,String provider,String externalId,String applicationUrl,String sourceUrl,String verifiedUrl,String hash) { }

    private Policy policy(long id) {
        var rows=jdbc.query("SELECT id,name,provider,external_id,application_url,source_url,verified_source_url,"+PolicyLinkService.POLICY_HASH+" AS hash FROM policy WHERE id=? AND lifecycle_status='ACTIVE'",
            (rs,n)->new Policy(id,rs.getString("name"),rs.getString("provider"),rs.getString("external_id"),rs.getString("application_url"),rs.getString("source_url"),rs.getString("verified_source_url"),rs.getString("hash")),id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"현재 제공되는 정책을 찾을 수 없습니다.");return rows.getFirst();
    }
    public History history(long id) {
        policy(id);
        var runs=jdbc.query("SELECT * FROM policy_link_discovery_run WHERE policy_id=? ORDER BY started_at DESC,id LIMIT 10",this::run,id);
        var candidates=jdbc.query("SELECT c.* FROM policy_link_discovery_candidate c WHERE c.policy_id=? ORDER BY c.checked_at DESC,c.score DESC,c.id LIMIT 30",this::candidate,id);
        return new History(runs,candidates);
    }
    public Run discover(long id,String requestedBy) {
        return links.locked(()->{
            var p=policy(id);var now=Instant.now();
            var previous=jdbc.query("SELECT * FROM policy_link_discovery_run WHERE policy_id=? ORDER BY started_at DESC,id LIMIT 1",this::run,id);
            if(!previous.isEmpty()) {
                var last=previous.getFirst();
                String hash=jdbc.queryForObject("SELECT policy_hash FROM policy_link_discovery_run WHERE id=?",String.class,last.id());
                // The minimum quiet period also applies when source content changes.
                if(!hash.equals(p.hash())&&last.startedAt().isAfter(now.minus(Duration.ofMinutes(15))))
                    throw new ResponseStatusException(HttpStatus.CONFLICT,"최근 탐색 이후 정책이 변경되었습니다. 15분 간격을 두고 새로 탐색해 주세요.");
                if(last.startedAt().isAfter(now.minus(Duration.ofMinutes(15)))||(hash.equals(p.hash())&&last.nextAttemptAt().isAfter(now)))return last;
                jdbc.update("UPDATE policy_link_discovery_run SET status='FAILED',finished_at=?,message='중단된 이전 탐색입니다.' WHERE id=? AND status='RUNNING'",ts(now),last.id());
            }
            var seeds=new LinkedHashSet<String>();
            for(String url:Arrays.asList(p.applicationUrl(),p.verifiedUrl(),p.sourceUrl()))addSeed(seeds,url);
            var providerSeeds=jdbc.queryForList("SELECT verified_source_url FROM policy WHERE provider=? AND source_link_published_usable AND verified_source_url IS NOT NULL ORDER BY source_link_verified_at DESC NULLS LAST,id LIMIT 3",String.class,p.provider());
            providerSeeds.forEach(url->addSeed(seeds,url));
            var selected=seeds.stream().limit(3).toList();UUID runId=UUID.randomUUID();
            int failures=previous.isEmpty()?0:jdbc.queryForObject("SELECT failure_count FROM policy_link_discovery_run WHERE id=?",Integer.class,previous.getFirst().id());
            jdbc.update("INSERT INTO policy_link_discovery_run(id,policy_id,policy_hash,policy_snapshot,seeds,requested_by,status,started_at,next_attempt_at) VALUES(?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),?,'RUNNING',?,?)",
                runId,id,p.hash(),json(Map.of("name",p.name(),"provider",p.provider(),"externalId",p.externalId())),json(selected),requestedBy,ts(now),ts(now.plus(Duration.ofMinutes(15))));
            try {
                var result=explorer.explore(new OfficialLinkExplorer.Target(p.name(),p.provider(),p.externalId()),selected);
                tx.executeWithoutResult(s->{
                    for(var visit:result.visits())event(runId,null,"FETCH",visit.url(),visit.status(),visit.httpStatus(),visit.reason());
                    for(var c:result.candidates()) {
                        UUID key=UUID.randomUUID();
                        jdbc.update("""
                            INSERT INTO policy_link_discovery_candidate(id,run_id,policy_id,url,discovered_from,anchor_text,score,check_status,checked_at,final_url,http_status,reason,title,excerpt,body_hash)
                            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                            """,key,runId,id,c.url(),c.discoveredFrom(),c.anchorText(),c.score(),c.check().status().name(),ts(Instant.now()),c.check().finalUrl(),c.check().httpStatus(),c.check().reason(),c.title(),c.excerpt(),c.bodyHash());
                        evidenceEvent(runId,key,"CHECK",c,requestedBy,c.check().reason());
                    }
                    boolean match=result.candidates().stream().anyMatch(c->c.check().status()==LinkCheckResult.Status.CONTENT_MATCH);
                    int nextFailures=match?0:Math.min(4,failures+1);
                    var next=Instant.now().plus(Duration.ofDays(match?1:Math.min(7,1L<<Math.max(0,nextFailures-1))));
                    jdbc.update("UPDATE policy_link_discovery_run SET status=?,finished_at=?,next_attempt_at=?,request_count=?,limited=?,failure_count=?,message=? WHERE id=?",
                        match?"COMPLETED":"NO_MATCH",ts(Instant.now()),ts(next),result.requests(),result.limited(),nextFailures,
                        match?"본문 일치 후보를 찾았습니다. 직접 검수 후 등록해 주세요.":selected.isEmpty()?"탐색할 공식 출발 주소가 없습니다. 주소를 직접 점검해 주세요.":"게시 가능한 본문을 확정하지 못했습니다. 후보와 요청 이력을 확인해 주세요.",runId);
                });
            } catch(RuntimeException failure) {
                jdbc.update("UPDATE policy_link_discovery_run SET status='FAILED',finished_at=?,next_attempt_at=?,failure_count=?,message='탐색을 완료하지 못했습니다. 자동 게시하지 않았습니다.' WHERE id=?",ts(Instant.now()),ts(now.plus(Duration.ofDays(1))),Math.min(4,failures+1),runId);
                event(runId,null,"RUN_FAILED","","FAILED",null,"탐색 중단으로 요청 수와 일부 관측 결과를 확인하지 못할 수 있습니다.");
            }
            return jdbc.queryForObject("SELECT * FROM policy_link_discovery_run WHERE id=?",this::run,runId);
        });
    }
    public Candidate recheck(long policyId,UUID candidateId) {
        return recheck(policyId,candidateId,"system");
    }
    public Candidate recheck(long policyId,UUID candidateId,String actor) {
        return links.locked(()->{
            var c=requiredCandidate(policyId,candidateId);requireCurrent(policyId,c.runId());
            if(!c.reviewStatus().equals("PENDING"))throw new ResponseStatusException(HttpStatus.CONFLICT,"검수 대기 후보만 다시 점검할 수 있습니다.");
            var previous=jdbc.queryForList("SELECT observed_at FROM policy_link_discovery_event WHERE candidate_id=? AND kind='RECHECK' ORDER BY observed_at DESC LIMIT 1",Timestamp.class,candidateId);
            if(!previous.isEmpty()&&previous.getFirst().toInstant().isAfter(Instant.now().minus(Duration.ofMinutes(15))))return c;
            // Same constrained client and request budget; preserve all previous observations.
            var p=policy(policyId);var result=explorer.recheck(new OfficialLinkExplorer.Target(p.name(),p.provider(),p.externalId()),c.url());
            var found=result.candidates().stream().filter(x->OfficialLinkExplorer.canonical(x.url()).equals(OfficialLinkExplorer.canonical(c.url()))).findFirst();
            if(found.isEmpty())throw new ResponseStatusException(HttpStatus.CONFLICT,"해당 후보의 본문을 다시 확인하지 못했습니다.");
            var page=found.get();tx.executeWithoutResult(s->{
                jdbc.update("UPDATE policy_link_discovery_candidate SET check_status=?,checked_at=?,final_url=?,http_status=?,reason=?,title=?,excerpt=?,body_hash=? WHERE id=?",page.check().status().name(),ts(Instant.now()),page.check().finalUrl(),page.check().httpStatus(),page.check().reason(),page.title(),page.excerpt(),page.bodyHash(),candidateId);
                evidenceEvent(c.runId(),candidateId,"RECHECK",page,actor,page.check().reason());
                for(var visit:result.visits())event(c.runId(),candidateId,"FETCH",visit.url(),visit.status(),visit.httpStatus(),visit.reason());
            });return requiredCandidate(policyId,candidateId);
        });
    }
    public Candidate approve(long policyId,UUID candidateId,String evidence,String reviewer) {
        var result=links.locked(()->tx.execute(s->{
            var c=requiredCandidate(policyId,candidateId);String expectedHash=requireCurrent(policyId,c.runId());
            if(!c.reviewStatus().equals("PENDING")||!c.checkStatus().equals("CONTENT_MATCH")||c.checkedAt().isBefore(Instant.now().minus(Duration.ofHours(24))))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"24시간 이내 본문 일치로 점검한 검수 대기 후보만 승인할 수 있습니다.");
            links.recordCheck(policyId,c.url(),new LinkCheckResult(LinkCheckResult.Status.CONTENT_MATCH,c.finalUrl(),c.httpStatus(),c.reason()),c.checkedAt(),expectedHash);
            links.approveChecked(policyId,c.url(),evidence,reviewer);
            jdbc.update("UPDATE policy_link_discovery_candidate SET review_status='APPROVED',reviewed_at=CURRENT_TIMESTAMP,reviewed_by=?,review_evidence=? WHERE id=?",reviewer,evidence.trim(),candidateId);
            jdbc.update("INSERT INTO policy_link_discovery_event(run_id,candidate_id,kind,url,status,http_status,reason,evidence,actor) VALUES(?,?,'APPROVE',?,'APPROVED',?,?,CAST(? AS jsonb),?)",
                c.runId(),candidateId,c.url(),c.httpStatus(),evidence.trim(),json(Map.of("bodyHash",c.bodyHash(),"policyHash",expectedHash,"checkedAt",c.checkedAt().toString())),reviewer);
            return requiredCandidate(policyId,candidateId);
        }));links.invalidate();return result;
    }
    public Map<String,Object> events(long policyId,UUID runId) {
        policy(policyId);
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM policy_link_discovery_run WHERE id=? AND policy_id=?)",Boolean.class,runId,policyId)))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"탐색 이력을 찾을 수 없습니다.");
        return Map.of("events",jdbc.query("SELECT kind,url,status,http_status,reason,observed_at,evidence,actor FROM (SELECT * FROM policy_link_discovery_event WHERE run_id=? ORDER BY id DESC LIMIT 100) e ORDER BY id",(rs,n)->{
            var row=new LinkedHashMap<String,Object>();for(String column:List.of("kind","url","status","reason","actor"))row.put(column,rs.getString(column));
            row.put("http_status",rs.getObject("http_status"));row.put("observed_at",rs.getTimestamp("observed_at").toInstant());
            try{row.put("evidence",rs.getString("evidence")==null?null:mapper.readTree(rs.getString("evidence")));}catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("보존 근거를 읽지 못했습니다.",e);}
            return row;
        },runId));
    }
    public Map<String,Integer> discoverDue(int limit) {
        if(limit<1||limit>5)throw new IllegalArgumentException("한 번에 1~5건만 탐색할 수 있습니다.");
        var ids=jdbc.queryForList("""
            SELECT p.id FROM policy p LEFT JOIN LATERAL(SELECT next_attempt_at FROM policy_link_discovery_run WHERE policy_id=p.id ORDER BY started_at DESC,id LIMIT 1) r ON true
            WHERE p.lifecycle_status='ACTIVE' AND (p.verified_source_url IS NULL OR NOT p.source_link_published_usable)
              AND (r.next_attempt_at IS NULL OR r.next_attempt_at<=CURRENT_TIMESTAMP)
            ORDER BY r.next_attempt_at NULLS FIRST,p.id LIMIT ?
            """,Long.class,limit);
        int completed=0;for(long id:ids){discover(id,"scheduler");completed++;}return Map.of("processed",completed);
    }
    private String requireCurrent(long id,UUID runId) {
        String hash=jdbc.queryForObject("SELECT policy_hash FROM policy_link_discovery_run WHERE id=?",String.class,runId);
        if(!policy(id).hash().equals(hash))throw new ResponseStatusException(HttpStatus.CONFLICT,"탐색 이후 정책 내용이 변경되었습니다. 새로 탐색해 주세요.");
        return hash;
    }
    private Candidate requiredCandidate(long policyId,UUID id){
        var rows=jdbc.query("SELECT * FROM policy_link_discovery_candidate WHERE id=? AND policy_id=?",this::candidate,id,policyId);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"후보를 찾을 수 없습니다.");return rows.getFirst();
    }
    private void addSeed(Set<String> seeds,String value){if(value!=null&&!io.aidlink.policy.application.PublicPolicyLink.usableUrl(value).isEmpty()){String url=OfficialLinkExplorer.canonical(value);if(!url.isEmpty())seeds.add(url);}}
    private void event(UUID run,UUID candidate,String kind,String url,String state,Integer code,String reason){jdbc.update("INSERT INTO policy_link_discovery_event(run_id,candidate_id,kind,url,status,http_status,reason) VALUES(?,?,?,?,?,?,?)",run,candidate,kind,url,state,code,reason);}
    private void evidenceEvent(UUID run,UUID candidate,String kind,OfficialLinkExplorer.Candidate c,String actor,String reason) {
        var evidence=new LinkedHashMap<String,Object>();evidence.put("title",c.title());evidence.put("excerpt",c.excerpt());evidence.put("bodyHash",c.bodyHash());evidence.put("finalUrl",c.check().finalUrl());
        jdbc.update("INSERT INTO policy_link_discovery_event(run_id,candidate_id,kind,url,status,http_status,reason,evidence,actor) VALUES(?,?,?,?,?,?,?,CAST(? AS jsonb),?)",run,candidate,kind,c.url(),c.check().status().name(),c.check().httpStatus(),reason,json(evidence),actor);
    }
    private String json(Object value){try{return mapper.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException(e);}}
    private Timestamp ts(Instant instant){return Timestamp.from(instant);}
    private Instant instant(ResultSet rs,String column)throws SQLException{var v=rs.getTimestamp(column);return v==null?null:v.toInstant();}
    private Run run(ResultSet rs,int n)throws SQLException{return new Run(rs.getObject("id",UUID.class),rs.getLong("policy_id"),rs.getString("status"),instant(rs,"started_at"),instant(rs,"finished_at"),instant(rs,"next_attempt_at"),rs.getInt("request_count"),rs.getBoolean("limited"),rs.getString("message"));}
    private Candidate candidate(ResultSet rs,int n)throws SQLException{return new Candidate(rs.getObject("id",UUID.class),rs.getObject("run_id",UUID.class),rs.getString("url"),rs.getString("discovered_from"),rs.getString("anchor_text"),rs.getInt("score"),rs.getString("check_status"),instant(rs,"checked_at"),rs.getString("final_url"),(Integer)rs.getObject("http_status"),rs.getString("reason"),rs.getString("title"),rs.getString("excerpt"),rs.getString("body_hash"),rs.getString("review_status"),rs.getString("reviewed_by"),rs.getString("review_evidence"));}
}
