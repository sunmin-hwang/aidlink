package io.aidlink.policy.link;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.sql.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

/** Existing database only; one UUID-owned row per test and transaction rollback. */
@EnabledIfEnvironmentVariable(named="AIDLINK_INITIAL_REVIEW_DB_TEST",matches="true")
class InitialPolicyReviewPostgresTest {
    Connection db;long id;String script;ObjectNode seed;final ObjectMapper mapper=new ObjectMapper();
    @BeforeEach void setup()throws Exception {
        String migration=new String(getClass().getResourceAsStream("/db/migration/V34__source_backed_initial_review.sql").readAllBytes(),StandardCharsets.UTF_8);
        int start=migration.indexOf("$seeds$")+7,end=migration.indexOf("$seeds$",start);
        seed=(ObjectNode)mapper.readTree(migration.substring(start,end)).get(0);
        String external="INITIAL-REVIEW:"+UUID.randomUUID();seed.put("externalId",external);
        db=DriverManager.getConnection(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD"));
        db.setAutoCommit(false);
        try(var insert=db.prepareStatement("INSERT INTO policy(external_id,name,provider,category,region_code,description,target_description,support_content,application_method,required_documents,application_url,source_url,analysis_status,application_period_raw) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,'RAW',?) RETURNING id")){
            insert.setString(1,external);int n=2;
            for(String key:new String[]{"name","provider","category","region_code","description","target_description","support_content","application_method","required_documents","application_url","source_url","application_period_raw"})insert.setString(n++,seed.path("snapshot").path(key).asText());
            try(var rows=insert.executeQuery()){rows.next();id=rows.getLong(1);}
        }
        script=migration.substring(0,start)+mapper.createArrayNode().add(seed)+migration.substring(end);
    }
    @AfterEach void cleanup()throws Exception {if(db!=null){try{db.rollback();}finally{db.close();}}}
    void apply()throws Exception{try(var statement=db.createStatement()){statement.execute(script);}}
    void update(String sql)throws Exception{try(var statement=db.createStatement()){statement.executeUpdate(sql+" WHERE policy_id="+id);}}
    String scalar(String sql)throws Exception{try(var statement=db.createStatement();var rows=statement.executeQuery(sql)){rows.next();return rows.getString(1);}}
    long count(String table)throws Exception{return Long.parseLong(scalar("SELECT count(*) FROM "+table+" WHERE policy_id="+id));}
    @Test void recordsEvidenceWithoutApprovalAndReapplicationIsIdempotent()throws Exception{
        apply();apply();assertThat(count("policy_rule_candidate")).isEqualTo(1);assertThat(count("policy_rule")).isEqualTo(1);
        assertThat(scalar("SELECT analysis_status||'|'||application_period_review_required||'|'||application_period_raw FROM policy WHERE id="+id)).isEqualTo("REVIEW_REQUIRED|true|상시신청");
        assertThat(count("policy_rule_version")).isZero();
        assertThat(scalar("SELECT candidate_json#>>'{initialReview,reviewType}' FROM policy_rule_candidate WHERE policy_id="+id)).isEqualTo("INITIAL_SOURCE_REVIEW");
        assertThat(scalar("SELECT status FROM policy_rule WHERE policy_id="+id)).isEqualTo("REVIEW_REQUIRED");
        assertThat(scalar("SELECT application_period_verified_at IS NULL AND source_link_verified_at IS NULL FROM policy WHERE id="+id)).isEqualTo("t");
    }
    @Test void changedSourceIsPreserved()throws Exception{
        try(var s=db.createStatement()){s.executeUpdate("UPDATE policy SET target_description='changed' WHERE id="+id);}
        apply();assertThat(count("policy_rule_candidate")).isZero();assertThat(count("policy_rule")).isZero();
    }
    @Test void existingHumanRuleAndCandidateArePreserved()throws Exception{
        try(var s=db.createStatement()){s.executeUpdate("INSERT INTO policy_rule(policy_id,rule_json,status) VALUES("+id+",'{}','HUMAN_VERIFIED')");}
        apply();assertThat(count("policy_rule_candidate")).isZero();assertThat(scalar("SELECT status FROM policy_rule WHERE policy_id="+id)).isEqualTo("HUMAN_VERIFIED");
        update("DELETE FROM policy_rule");
        try(var s=db.createStatement()){s.executeUpdate("INSERT INTO policy_rule_candidate(policy_id,source_text_hash,candidate_json,parser_model) VALUES("+id+",repeat('a',64),'{}','existing')");}
        apply();assertThat(count("policy_rule_candidate")).isEqualTo(1);assertThat(count("policy_rule")).isZero();
    }
    @Test void reviewedPeriodAndInactivePolicyArePreserved()throws Exception{
        try(var s=db.createStatement()){s.executeUpdate("UPDATE policy SET application_period_verified_at=now() WHERE id="+id);}
        apply();assertThat(count("policy_rule_candidate")).isZero();
        try(var s=db.createStatement()){s.executeUpdate("UPDATE policy SET application_period_verified_at=NULL,lifecycle_status='ARCHIVED',archived_at=now() WHERE id="+id);}
        apply();assertThat(count("policy_rule_candidate")).isZero();
    }
    @Test void expectedExistingDraftIsRetainedButDifferentDraftIsNotOverwritten()throws Exception{
        var original=seed.get("rule");seed.set("previousRule",original);
        String start=script.substring(0,script.indexOf("$seeds$")+7),end=script.substring(script.indexOf("$seeds$",script.indexOf("$seeds$")+7));
        script=start+mapper.createArrayNode().add(seed)+end;
        try(var s=db.prepareStatement("INSERT INTO policy_rule(policy_id,rule_json,status) VALUES(?,CAST(? AS jsonb),'REVIEW_REQUIRED')")){s.setLong(1,id);s.setString(2,original.toString());s.executeUpdate();}
        apply();assertThat(count("policy_rule_candidate")).isEqualTo(1);
        update("DELETE FROM policy_rule_candidate");update("UPDATE policy_rule SET rule_json='{}'");
        apply();assertThat(count("policy_rule_candidate")).isZero();assertThat(scalar("SELECT rule_json::text FROM policy_rule WHERE policy_id="+id)).isEqualTo("{}");
    }
}
