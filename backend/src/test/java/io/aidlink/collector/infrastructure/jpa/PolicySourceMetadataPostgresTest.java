package io.aidlink.collector.infrastructure.jpa;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.aidlink.collector.application.Gov24PolicyNormalizer;
import io.aidlink.collector.domain.*;
import io.aidlink.policy.domain.PolicyAnalysisStatus;
import io.aidlink.policy.infrastructure.jpa.*;
import io.aidlink.user.application.AccountLifecycleService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"aidlink.redis.enabled=false","aidlink.collector.gov24.scheduling-enabled=false"})
@ActiveProfiles("postgres")
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named="AIDLINK_SOURCE_METADATA_DB_TEST",matches="true")
class PolicySourceMetadataPostgresTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PolicyJpaRepository policies;
    @Autowired JpaNormalizedPolicyStore store;
    @Autowired Gov24PolicyNormalizer normalizer;
    @Autowired ObjectMapper mapper;
    @Autowired MockMvc mvc;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @MockitoBean(name="taskScheduler") TaskScheduler scheduler;
    @MockitoBean AccountLifecycleService lifecycle;
    static final String PREFIX="SOURCE-METADATA-IT-";

    @BeforeEach void disableBackgroundWork() { when(lifecycle.available()).thenReturn(true); }

    private long fixture(String key) {
        return policies.saveAndFlush(new PolicyEntity("GOV24:"+PREFIX+key,"수정일 검증 "+key,"시험기관","생활안정",
                "NATIONWIDE","설명","대상","지원",null,null,"신청기한: 상시신청","서류",
                "https://example.org/apply","https://example.org/source",PolicyAnalysisStatus.RAW,null)).getId();
    }
    private void raw(String key, String json, int version) {
        jdbc.update("INSERT INTO raw_policy(source,external_id,raw_payload,content_hash,collected_at) VALUES('GOV24',?,?::jsonb,?,?)",
                PREFIX+key,json,(key+version).repeat(64).substring(0,64),java.sql.Timestamp.from(Instant.parse("2026-12-01T00:00:00Z").plusSeconds(version)));
    }
    private void backfill() {
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
            ScriptUtils.executeSqlScript(connection,new ClassPathResource("db/migration/V27__backfill_official_policy_update_dates.sql"));
            return null;
        });
    }
    @Test void backfillUsesLatestOfficialAliasesAndDoesNotInventMissingOrInvalidDates() {
        long valid=fixture("valid"),alias=fixture("alias"),invalid=fixture("invalid"),missing=fixture("missing"),existing=fixture("existing");
        raw("valid","{\"수정일시\":\"2026-08-11\"}",1);
        raw("alias","{\"수정일시\":\" \",\"수정일\":\"2026-09-12\"}",1);
        raw("invalid","{\"수정일시\":\"2026-08-11\"}",1);
        raw("invalid","{\"수정일시\":\"2026-02-30\"}",2);
        raw("missing","{\"등록일시\":\"20261202130000\"}",1);
        raw("existing","{\"updatedAt\":\"2026-08-11\"}",1);
        jdbc.update("UPDATE policy SET source_updated_at='2026-10-08T00:30:00Z' WHERE id=?",existing);
        backfill();
        assertThat(date(valid)).isEqualTo(Instant.parse("2026-08-10T15:00:00Z"));
        assertThat(date(alias)).isEqualTo(Instant.parse("2026-09-11T15:00:00Z"));
        assertThat(date(invalid)).isNull();assertThat(date(missing)).isNull();
        assertThat(date(existing)).isEqualTo(Instant.parse("2026-10-08T00:30:00Z"));
        backfill();assertThat(date(valid)).isEqualTo(Instant.parse("2026-08-10T15:00:00Z"));
    }
    private Instant date(long id) {
        var value=jdbc.queryForObject("SELECT source_updated_at FROM policy WHERE id=?",java.sql.Timestamp.class,id);
        return value==null?null:value.toInstant();
    }
    @Test void recollectionPreservesReviewedSourceAndDeadlineWhilePublishingSeparateDates() throws Exception {
        long id=fixture("recollect");
        jdbc.update("UPDATE policy SET verified_source_url='https://example.org/reviewed',source_link_verified_at=now(),"+
                "source_link_review_evidence='검수한 정책별 지원 대상 및 신청 절차를 확인한 근거',"+
                "application_period_verified_at=now(),verified_application_end='2099-12-31',application_end='2099-12-31' WHERE id=?",id);
        entityManager.clear();
        var payload=mapper.readTree("{\"서비스명\":\"수정일 검증 recollect\",\"수정일시\":\"2026-08-11\",\"상세조회URL\":\"https://example.org/raw\",\"신청기한\":\"상시신청\"}");
        store.upsert(normalizer.normalize(new RawPolicyDocument(PolicySource.GOV24,PREFIX+"recollect",payload)),CollectionChangeType.UPDATED,Instant.parse("2026-12-02T04:00:46Z"));
        mvc.perform(get("/api/v1/policies/"+id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceUpdatedAt").value("2026-08-10T15:00:00Z"))
                .andExpect(jsonPath("$.lastCollectedAt").value("2026-12-02T04:00:46Z"))
                .andExpect(jsonPath("$.sourceUrl").value("https://example.org/reviewed"))
                .andExpect(jsonPath("$.applicationEnd").value("2099-12-31"));
    }
}
