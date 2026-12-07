package io.aidlink.briefing;

import io.aidlink.briefing.application.*;
import io.aidlink.policy.application.PolicyCatalog;
import io.aidlink.policy.domain.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Exact UUID-owned rows only; no application context, scheduler or table-wide cleanup. */
@EnabledIfEnvironmentVariable(named="AIDLINK_WEEKLY_CONTENT_DB_TEST",matches="true")
class WeeklyContentPostgresTest {
    JdbcTemplate jdbc;PolicyCatalog catalog;WeeklyBriefingCandidates candidates;
    long userId;String prefix;List<Long> ids=new ArrayList<>();Map<Long,Policy> policies=new HashMap<>();
    Instant now=Instant.parse("2031-01-09T00:00:00Z");
    @BeforeAll static void migrate() {org.flywaydb.core.Flyway.configure().dataSource(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD")).load().migrate();}
    @BeforeEach void setup() {
        jdbc=new JdbcTemplate(new DriverManagerDataSource(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD")));
        prefix="weekly-content-"+UUID.randomUUID();
        userId=jdbc.queryForObject("INSERT INTO app_user(email,role,password_hash) VALUES(?,'ROLE_USER','disabled') RETURNING id",Long.class,prefix+"@example.test");
        catalog=mock(PolicyCatalog.class);when(catalog.findById(anyLong())).thenAnswer(i->Optional.ofNullable(policies.get(i.getArgument(0))));
        candidates=new WeeklyBriefingCandidates(jdbc,catalog);
    }
    long policy(String suffix,String region) {
        String ext=prefix+suffix;
        long id=jdbc.queryForObject("INSERT INTO policy(external_id,name,provider,category,region_code,description,target_description,support_content,application_method,application_url,source_url,analysis_status) VALUES(?,?,'기관','교육',?,'설명','대상','지원','상시','','','RAW') RETURNING id",Long.class,ext,ext,region);
        ids.add(id);
        jdbc.update("INSERT INTO policy_source(policy_id,source,external_id,source_url) VALUES(?,'WEEKLY_TEST',?,'')",id,ext);
        policies.put(id,new Policy(id,ext,ext,"기관","교육",region,"설명","대상","지원",null,null,"상시","","","",null,PolicyAnalysisStatus.RAW,null));return id;
    }
    void raw(long id,int day,String payload) {
        jdbc.update("INSERT INTO raw_policy(source,external_id,raw_payload,content_hash,collected_at) VALUES('WEEKLY_TEST',?,CAST(? AS jsonb),?,?)",policies.get(id).externalId(),payload,String.format("%064d",day+100),Timestamp.from(now.plus(Duration.ofDays(day))));
    }
    @AfterEach void clean() {
        for(long id:ids){jdbc.update("DELETE FROM raw_policy WHERE source='WEEKLY_TEST' AND external_id=?",policies.get(id).externalId());jdbc.update("DELETE FROM policy WHERE id=? AND external_id=?",id,policies.get(id).externalId());}
        if(userId!=0)jdbc.update("DELETE FROM app_user WHERE id=? AND email=?",userId,prefix+"@example.test");
    }
    @Test void sourceChangeCombinationsUsePreviousVersionsAndSavedPoliciesAcrossRegions() {
        long changed=policy("-changed","SEOUL"),contact=policy("-contact","SEOUL"),fresh=policy("-fresh","SEOUL"),saved=policy("-saved","BUSAN"),excluded=policy("-excluded","BUSAN");
        raw(changed,-20,"{\"지원대상\":\"청년\"}");raw(changed,-2,"{\"지원대상\":\"청년과 학생\"}");
        raw(contact,-20,"{\"target\":\"학생\",\"phone\":\"old\"}");raw(contact,-2,"{\"target\":\"학생\",\"phone\":\"new\"}");
        raw(fresh,-1,"{\"target\":\"학생\"}");raw(fresh,1,"{\"target\":\"미래 변경\"}");
        raw(saved,-20,"{}");raw(saved,-1,"{\"deadline\":\"상시 접수\"}");raw(excluded,-1,"{}");
        jdbc.update("INSERT INTO policy_bookmark(user_id,policy_id) VALUES(?,?)",userId,saved);
        var result=candidates.load(userId,"SEOUL",now);
        assertThat(result.signals().get(changed)).containsExactly("최근 7일 대상·신청 조건 변경 감지");
        assertThat(result.signals().get(fresh)).containsExactly("최근 7일 신규 수집");
        assertThat(result.signals().get(saved)).containsExactly("저장한 정책","최근 7일 대상·신청 조건 변경 감지");
        assertThat(result.changes().get(changed)).singleElement().asString().contains("지원 대상", "이전: 청년", "변경 후: 청년과 학생");
        assertThat(result.changes().get(saved)).singleElement().asString().contains("신청 기한", "원문에 기재 없음", "상시 접수");
        assertThat(result.changes()).doesNotContainKeys(contact,fresh,excluded);
        assertThat(result.signals()).doesNotContainKeys(contact,excluded);
        assertThat(result.limited()).isFalse();
        assertThat(candidates.load(userId,null,now).signals()).containsKey(excluded);
    }
    @Test void oldFirstCollectionIsNotNewAndRuleRevisionIsAChange() {
        long id=policy("-rule","SEOUL");raw(id,-7,"{}");
        assertThat(candidates.load(userId,"SEOUL",now).signals()).doesNotContainKey(id);
        jdbc.update("INSERT INTO policy_rule_version(policy_id,version,rule_json,effective_from) VALUES(?,1,'{}',?)",id,Timestamp.from(now.minus(Duration.ofDays(20))));
        jdbc.update("INSERT INTO policy_rule_version(policy_id,version,rule_json,effective_from) VALUES(?,2,'{\"changed\":true}',?)",id,Timestamp.from(now.minusSeconds(1)));
        assertThat(candidates.load(userId,"SEOUL",now).signals().get(id)).containsExactly("최근 7일 대상·신청 조건 변경 감지");
    }
    @Test void unchangedRuleReapprovalIsNotAConditionChange() {
        long id=policy("-same-rule","SEOUL");raw(id,-20,"{}");
        for(int version:List.of(1,2))jdbc.update("INSERT INTO policy_rule_version(policy_id,version,rule_json,effective_from) VALUES(?,?,'{}',?)",id,version,Timestamp.from(now.minus(Duration.ofDays(version==1?20:1))));
        assertThat(candidates.load(userId,"SEOUL",now).signals()).doesNotContainKey(id);
    }
    @Test void sourceWhitespaceEditsAreNotAConditionChange() {
        long id = policy("-formatting-only", "SEOUL");
        raw(id, -20, "{\"target\":\"만40세 이상\\n서울시민\",\"deadline\":\"상시접수\"}");
        raw(id, -1, "{\"target\":\"만 40세 이상 서울시민\",\"deadline\":\"상시 접수\"}");
        var result = candidates.load(userId, "SEOUL", now);
        assertThat(result.signals()).doesNotContainKey(id);
        assertThat(result.changes()).doesNotContainKey(id);
    }
}
