-- Five source-backed initial reviews; no HUMAN_VERIFIED, periods or link approval.
-- Exact source snapshots and existing draft equality protect changed/reviewed data.
-- Reapplicable in one transaction; skipped cases must be inspected after deployment.
DO $review$
DECLARE
    seed jsonb;
    p policy%ROWTYPE;
    current_rule policy_rule%ROWTYPE;
    applied integer := 0;
BEGIN
    FOR seed IN SELECT value FROM jsonb_array_elements($seeds$
[
  {
    "externalId": "GOV24:318000000413",
    "snapshot": {
      "name": "청년 국가자격시험 응시료 지원",
      "provider": "서울특별시 영등포구",
      "category": "고용·창업",
      "region_code": "SEOUL",
      "description": "영등포구 거주 미취업 청년에 대한 국가자격시험 응시료 실비 지원",
      "target_description": "지원대상: 연령: 19~39세 청년\r\n거주기간: 신청일 기준 1개월 이상 영등포구에 주민등록을 두고 있는 자\r\n근로이력: 신청일 현재 미취업자 및 사업자등록사실이 없는 자(사업자등록사실이 있는 경우 휴업중인 자)\r\n시험종류: 당해연도 실시한 어학, 한국사, 국가공인자격시험(국가기술, 국가전문, 국가공인민간) 등",
      "support_content": "청년 국가자격시험 응시료 지원\r\n - 영등포구 거주 청년\r\n - 미취업 청년 및 사업자등록 사실이 없는 자 (사업자등록사실이 있는 경우 휴업중인 자)\r\n - 응시한 시험에 대한 응시료 실비 지원",
      "application_method": "온라인 신청: 영등포구청 홈페이지 - 국가자격응시료\n\n신청기한: 상시신청",
      "required_documents": "개인정보 수집·이용·제공 및 고유식별정보 처리에 관한 동의서 및 행정정보 공동이용 사전동의서\r\n주민등록표 초본\r\n건강보험자격득실확인서\r\n사실증명(사업자등록사실여부)\r\n응시 사실 확인 증빙\r\n응시료 결제 영수증\r\n통장 사본",
      "application_url": "https://www.ydp.go.kr/www/contents.do?key=5998",
      "source_url": "https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl?svcSeq=2167716&bnefType=all&svcId=318000000413",
      "application_period_raw": "상시신청"
    },
    "previousRule": null,
    "rule": {
      "type": "CONDITION",
      "field": "MANUAL_REVIEW",
      "operator": "REQUIRED",
      "expectedValues": [],
      "description": "공식 예산 소진 종료 안내 확인: 접수 재개 여부·해당 연도·거주기간·근로 예외·중복수급을 기관에 확인",
      "sourceText": "2026.9.1 기준 예산 소진 종료"
    },
    "ambiguities": [
      "공식 본문은 2026.9.1 기준 예산 소진 종료를 안내하지만 수집본은 상시신청이다. 현재 신청 가능으로 해석하지 않는다.",
      "19~39세와 1987~2007년 출생 기준이 함께 있어 평가일의 만 나이로 단순 치환하지 않는다.",
      "단기·주30시간 이하 근로 예외와 휴업 사업자·동일 연도 중복수급 제한은 개인 프로필만으로 판정할 수 없다."
    ],
    "periodConflict": true,
    "evidence": {
      "reviewType": "INITIAL_SOURCE_REVIEW",
      "preparedOn": "2026-12-06",
      "preparedBy": "codex-initial-review",
      "url": "https://www.ydp.go.kr/www/contents.do?key=5998",
      "observedFinalUrl": "https://www.ydp.go.kr/www/contents.do?key=5998",
      "httpStatus": 200,
      "bodySha256": "9c550e4a4302e190bfccd5330938ebd5c8a36c234143ac498fd2fbf978212850",
      "scope": "조건 초안·충돌 기록이며 HUMAN_VERIFIED/현재 접수 확인이 아님"
    }
  },
  {
    "externalId": "GOV24:453000000196",
    "snapshot": {
      "name": "지역사랑상품권(서산사랑상품권)",
      "provider": "충청남도 서산시",
      "category": "생활안정",
      "region_code": "CHUNGNAM",
      "description": "서산사랑상품권 구매자에게 구매 시 10% 할인 지원",
      "target_description": "지원대상: ○ 만 19세 이상",
      "support_content": "○ 상품권 할인율: 상시, 명절 10%\r\n○ 1인 월 구입한도액: 상시 40만원/ 명절 50만원",
      "application_method": "○ 지류상품권 : 방문 구입\r\n    - 관내 농협, 새마을금고, 신협, 하나은행, 산림조합, 서산우체국, 수협\r\n○ 모바일상품권 : 지역상품권 chak 어플에서 구입\n\n신청기한: 매월 선착순 판매",
      "required_documents": "신분증",
      "application_url": "https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl?svcSeq=1005047&bnefType=all&svcId=453000000196",
      "source_url": "https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl?svcSeq=1005047&bnefType=all&svcId=453000000196",
      "application_period_raw": "매월 선착순 판매"
    },
    "previousRule": {
      "type": "AND",
      "children": [
        {
          "type": "CONDITION",
          "field": "AGE",
          "operator": "GTE",
          "sourceText": "만 19세 이상",
          "description": "만 19세 이상",
          "expectedValues": [
            "19"
          ]
        },
        {
          "type": "CONDITION",
          "field": "MANUAL_REVIEW",
          "operator": "REQUIRED",
          "sourceText": "매월 선착순 판매",
          "description": "신분증 지참·본인 구매 여부와 선착순 판매 잔여분 확인",
          "expectedValues": []
        }
      ]
    },
    "rule": {
      "type": "AND",
      "children": [
        {
          "type": "CONDITION",
          "field": "AGE",
          "operator": "GTE",
          "sourceText": "만 19세 이상",
          "description": "만 19세 이상",
          "expectedValues": [
            "19"
          ]
        },
        {
          "type": "CONDITION",
          "field": "MANUAL_REVIEW",
          "operator": "REQUIRED",
          "sourceText": "매월 선착순 판매",
          "description": "신분증 지참·본인 구매 여부와 선착순 판매 잔여분 확인",
          "expectedValues": []
        }
      ]
    },
    "ambiguities": [
      "공식 이용규약에서 만19세 이상 본인 구매·신분증·대리구매 불가를 재확인했다.",
      "규약의 적용 대상은 금액이 표시된 상품권이다. 모바일 상품권의 세부 이용 조건과 현재 할인율·월 한도·잔여 예산은 별도 확인한다.",
      "서산시 제공 정책이라는 사실을 거주 자격 제한으로 만들지 않는다."
    ],
    "periodConflict": false,
    "evidence": {
      "reviewType": "INITIAL_SOURCE_REVIEW",
      "preparedOn": "2026-12-06",
      "preparedBy": "codex-initial-review",
      "url": "https://www.seosan.go.kr/www/contents.do?key=5012",
      "observedFinalUrl": "https://www.seosan.go.kr/www/contents.do?key=5012",
      "httpStatus": 200,
      "bodySha256": "b213fbbda26dc5e228d29b302396b8892bc3dd79ccc2ce18409eaa3b61a57863",
      "scope": "조건 초안·충돌 기록이며 HUMAN_VERIFIED/현재 접수 확인이 아님"
    }
  },
  {
    "externalId": "GOV24:B55273500017",
    "snapshot": {
      "name": "창업에듀",
      "provider": "창업진흥원",
      "category": "고용·창업",
      "region_code": "NATIONWIDE",
      "description": "전국민 대상 창업 교육 제공",
      "target_description": "지원대상: 전국민",
      "support_content": "전국민 대상 창업 교육 제공",
      "application_method": "○ 온라인 신청 \r\n-누리집:www.k-startup.go.kr/edu 회원가입후진행\n\n신청기한: 상시신청",
      "required_documents": "해당없음",
      "application_url": "http://www.k-startup.go.kr/edu",
      "source_url": "https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl?svcSeq=2150422&bnefType=all&svcId=B55273500017",
      "application_period_raw": "상시신청"
    },
    "previousRule": {
      "type": "CONDITION",
      "field": "MANUAL_REVIEW",
      "operator": "REQUIRED",
      "sourceText": "회원가입후진행",
      "description": "K-Startup 회원가입·수강할 강좌의 이용 조건 확인",
      "expectedValues": []
    },
    "rule": {
      "type": "CONDITION",
      "field": "MANUAL_REVIEW",
      "operator": "REQUIRED",
      "sourceText": "회원가입후진행",
      "description": "K-Startup 회원가입·수강할 강좌의 이용 조건 확인",
      "expectedValues": []
    },
    "ambiguities": [
      "공식 소개에서 예비창업자를 위한 무료 온라인 교육을 확인했다. 회원가입·실제 강좌별 이용 조건은 별도 확인한다.",
      "특정 강의 영상 정비/종료 공지를 창업에듀 전체 사업의 신청 종료로 해석하지 않는다.",
      "연령·소득·사업자등록 제한을 임의로 추가하지 않는다."
    ],
    "periodConflict": false,
    "evidence": {
      "reviewType": "INITIAL_SOURCE_REVIEW",
      "preparedOn": "2026-12-06",
      "preparedBy": "codex-initial-review",
      "url": "https://www.k-startup.go.kr/edu/home/direct/intro/intro",
      "observedFinalUrl": "https://www.k-startup.go.kr/edu/home/direct/intro/intro",
      "httpStatus": 200,
      "bodySha256": "42d87786f48a1d83ddf3f43aeddc2bf15b3946b27fec846a39a14a6da659d29c",
      "scope": "조건 초안·충돌 기록이며 HUMAN_VERIFIED/현재 접수 확인이 아님"
    }
  },
  {
    "externalId": "GOV24:B55370100033",
    "snapshot": {
      "name": "서민금융진흥원 금융교육",
      "provider": "서민금융진흥원",
      "category": "생활안정",
      "region_code": "NATIONWIDE",
      "description": "서민·취약계층 등이 금융 소비자로서 적절한 의사결정을 수행할 수 있도록 경제·금융교육 실시",
      "target_description": "지원대상: 전국민",
      "support_content": "(재무설계) 재무설계 필요성, 재무설계 방법, 연령대별 재무설계 등\r\n(저축과 소비) 금융상품 선택법과 합리적인 소비관리\r\n(부채관리) 대출상품 선택방법, 부채수준 판단 등\r\n(신용관리) 신용관리의 필요성 및 신용관리 방법\r\n(금융사기예방) 불법추심, 불법사금융, 금융사기 예방\r\n※ (체험형 교육) 고령층 대상 금융사기예방 게임북(노다지)\r\n(서민금융제도 이해) 서민금융제도 및 채무자 지원제도\r\n(생활·복지) 주택 및 일자리 지원제도, 생활위기와 생계유지 문제 지원제도\r\n(창업금융) 창업지원 금융서비스 지원제도 등\r\n(금융생활) 청소년 진로·금융생활 보드게임(초·중학생)\r\n(디지털 금융교육) 고령층 대상 키오스크, 은행업무, 페이결제 등",
      "application_method": "교육수요기관이 금융교육포털(edu.kinfa.or.kr)에서 원하는 주제로 교육신청 후 수강\r\nㅇ온라인교육 : 금융교육포털에 접속 후, 무료 수강(PC, 모바일 모두 이용 가능)\r\nㅇ방문교육 : 강사가 방문하여 교육 실시\r\n※ 단, 교육 대상 인원 20명 이상 시 개설 가능\r\nㅇ 온택트교육 : 강사가 화상강의시스템 또는 메타버스 플랫폼을 통해 실시간 금융교육\r\n- 공개교육 : 정해진 교육일정, 주제로 교육 신청\r\n- 기관교육 : 희망하는 일정, 주제를 자유롭게 신청\r\n※ 단, 교육 대상 인원 20명 이상 시 개설 가능\n\n신청기한: 상시신청",
      "required_documents": "해당없음",
      "application_url": "http://edu.kinfa.or.kr",
      "source_url": "https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl?svcSeq=2149520&bnefType=all&svcId=B55370100033",
      "application_period_raw": "상시신청"
    },
    "previousRule": {
      "type": "CONDITION",
      "field": "MANUAL_REVIEW",
      "operator": "REQUIRED",
      "sourceText": "교육 대상 인원 20명 이상 시 개설 가능",
      "description": "온라인·방문·온택트 교육 방식과 단체 인원 요건 확인",
      "expectedValues": []
    },
    "rule": {
      "type": "CONDITION",
      "field": "MANUAL_REVIEW",
      "operator": "REQUIRED",
      "sourceText": "교육 대상 인원 20명 이상 시 개설 가능",
      "description": "온라인·방문·온택트 교육 방식과 단체 인원 요건 확인",
      "expectedValues": []
    },
    "ambiguities": [
      "기존 제공기관 상세 주소는 현재 기관 첫 화면으로 이동하여 해당 본문을 직접 재확인하지 못했다. 정상 원문으로 승인하지 않는다.",
      "온라인 무료 수강과 방문·온택트 단체 교육의 조건을 구분하며 20명을 개인 가구원수로 변환하지 않는다.",
      "기존 초안을 보존하되 제공기관의 현재 교육 안내 및 대상·인원 조건은 재확인 필요다."
    ],
    "periodConflict": false,
    "evidence": {
      "reviewType": "INITIAL_SOURCE_REVIEW",
      "preparedOn": "2026-12-06",
      "preparedBy": "codex-initial-review",
      "url": "https://www.kinfa.or.kr/financialLife/financialEducation.do",
      "observedFinalUrl": "https://www.kinfa.or.kr:443/",
      "httpStatus": 200,
      "bodySha256": "17ee140a42fbf5adab657c83ecf879762082b8aba08bed95c3e1a9229f813611",
      "scope": "조건 초안·충돌 기록이며 HUMAN_VERIFIED/현재 접수 확인이 아님"
    }
  },
  {
    "externalId": "GOV24:O00108600005",
    "snapshot": {
      "name": "치매조기검진사업",
      "provider": "충청남도공주의료원",
      "category": "보건·의료",
      "region_code": "CHUNGNAM",
      "description": "만60세이상 어르신에게 치매 조기 검진 지원",
      "target_description": "지원대상: 1. 공주시 및 청양군에 거주하는 만 60세 노인으로 보건소장이 치매예방 및 관리를 위하여 치매정밀검진이 필요하다고 인정 하는자.\r\n2. 치매안심센터 이용자 주소지 제한 완화 제도로 주민등록상 주소지가 아니더라도 타지역(실거주지)에서도 이용이 가능함.\r\n    (치매검진비 지원의 경우 주소지 외 협력병원에서 검사를 받은 경우 해당 주민등록상 주소지 치매안심센터로 직접 신청)",
      "support_content": "치매 검진 및 검사(혈액 검사 및 CT)",
      "application_method": "○ 방문 신청\r\n - 보건소 : 공주 & 청양내 보건소 방문 신청\n\n신청기한: 상시신청",
      "required_documents": "해당없음",
      "application_url": "https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl?svcSeq=2001904&bnefType=all&svcId=O00108600005",
      "source_url": "https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl?svcSeq=2001904&bnefType=all&svcId=O00108600005",
      "application_period_raw": "상시신청"
    },
    "previousRule": null,
    "rule": {
      "type": "CONDITION",
      "field": "MANUAL_REVIEW",
      "operator": "REQUIRED",
      "expectedValues": [],
      "description": "공주·청양 기본 대상 및 보건소장 인정, 타지역 실거주 이용·검진비 지원 절차를 보건소에 확인",
      "sourceText": "공주시 및 청양군 거주 만60세 대상과 보건소장 인정"
    },
    "ambiguities": [
      "제공기관 페이지의 공주·청양/60세 이상/기관 인정 요건은 확인했다.",
      "수집본의 타지역 실거주 이용 및 주소지 치매안심센터 비용 신청 예외는 해당 제공기관 본문에서 확인되지 않았다.",
      "광역 CHUNGNAM 지역값을 공주·청양 주소지 요건으로 대체하거나 타지역을 탈락으로 확정하지 않는다. 나이·지역만으로 신청 가능을 판단하지 않는다."
    ],
    "periodConflict": false,
    "evidence": {
      "reviewType": "INITIAL_SOURCE_REVIEW",
      "preparedOn": "2026-12-06",
      "preparedBy": "codex-initial-review",
      "url": "https://gjmc.or.kr/content/94",
      "observedFinalUrl": "https://gjmc.or.kr/content/94",
      "httpStatus": 200,
      "bodySha256": "e036944c20dbc89486e9c5cda3f0c7b90c25cc7aaeb1377d23141094d5a53d86",
      "scope": "조건 초안·충돌 기록이며 HUMAN_VERIFIED/현재 접수 확인이 아님"
    }
  }
]
$seeds$::jsonb) LOOP
        SELECT * INTO p FROM policy WHERE external_id=seed->>'externalId' FOR UPDATE;
        IF NOT FOUND THEN
            RAISE NOTICE 'initial review: missing %',seed->>'externalId'; CONTINUE;
        END IF;
        IF p.lifecycle_status<>'ACTIVE' OR p.analysis_status NOT IN ('RAW','REVIEW_REQUIRED')
           OR NOT(to_jsonb(p) @> (seed->'snapshot'))
           OR ((seed->>'periodConflict')::boolean AND p.application_period_verified_at IS NOT NULL)
           OR EXISTS(SELECT 1 FROM policy_rule_candidate WHERE policy_id=p.id)
           OR EXISTS(SELECT 1 FROM policy_rule_version WHERE policy_id=p.id)
        THEN
            RAISE NOTICE 'initial review: changed/reviewed %; preserved',p.external_id; CONTINUE;
        END IF;
        SELECT * INTO current_rule FROM policy_rule WHERE policy_id=p.id FOR UPDATE;
        IF (FOUND AND (current_rule.status<>'REVIEW_REQUIRED'
                OR seed->'previousRule'='null'::jsonb OR current_rule.rule_json<>seed->'previousRule'))
           OR (NOT FOUND AND seed->'previousRule'<>'null'::jsonb)
        THEN
            RAISE NOTICE 'initial review: different draft %; preserved',p.external_id; CONTINUE;
        END IF;
        INSERT INTO policy_rule_candidate(policy_id,source_text_hash,candidate_json,parser_model)
        VALUES(p.id,encode(sha256(convert_to((seed->'snapshot')::text,'UTF8')),'hex'),
            jsonb_build_object('rule',seed->'rule','ambiguities',seed->'ambiguities','initialReview',seed->'evidence','sourceSnapshot',seed->'snapshot'),
            'source-backed-initial-review');
        INSERT INTO policy_rule(policy_id,rule_json,status)
        VALUES(p.id,seed->'rule','REVIEW_REQUIRED')
        ON CONFLICT(policy_id) DO NOTHING;
        UPDATE policy SET analysis_status='REVIEW_REQUIRED',updated_at=CURRENT_TIMESTAMP,
            application_period_review_required=application_period_review_required OR (seed->>'periodConflict')::boolean
        WHERE id=p.id;
        INSERT INTO admin_review(policy_id,reason,priority_score,status)
        VALUES(p.id,'UNSUPPORTED_EXPRESSION',70,'OPEN')
        ON CONFLICT(policy_id,reason) WHERE status IN ('OPEN','IN_PROGRESS') DO NOTHING;
        applied:=applied+1;
        RAISE NOTICE 'initial review: draft recorded %',p.external_id;
    END LOOP;
    RAISE NOTICE 'initial review: % drafts recorded (maximum 5)',applied;
END
$review$;
