package io.aidlink.policy.infrastructure.jpa;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import io.aidlink.policy.application.PolicyCatalog;
import io.aidlink.policy.domain.PolicyAnalysisStatus;
import io.aidlink.user.application.AccountLifecycleService;
import java.time.*;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.when;

@SpringBootTest(properties={"aidlink.redis.enabled=false","aidlink.collector.gov24.scheduling-enabled=false"})
@ActiveProfiles("postgres")
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named="AIDLINK_CATEGORY_DB_TEST",matches="true")
class PolicyCategoryPostgresTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PolicyJpaRepository repository;
    @Autowired PolicyCatalog catalog;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoBean(name="taskScheduler") TaskScheduler scheduler;
    @MockitoBean AccountLifecycleService lifecycle;
    static final String PREFIX="CATEGORY-CONTRACT-IT:", PROVIDER="분야계약시험기관";

    @BeforeEach void fixtures() {
        when(lifecycle.available()).thenReturn(true);
        for(int i=0;i<5;i++) {
            var entity=new PolicyEntity(PREFIX+i,"분야계약시험 "+i,PROVIDER,
                    i<2?"분야계약-A":i==2?"분야계약-B":"분야계약-비공개"+i,
                    i==0?"NATIONWIDE":"SEOUL","분야계약시험","지원 대상","지원 내용",
                    LocalDate.of(2020,1,1),LocalDate.of(2099,12,31),"신청기한: 상시신청","서류",
                    "https://example.org/apply","https://example.org/source",PolicyAnalysisStatus.RAW,Instant.parse("2026-12-01T00:00:00Z"));
            repository.saveAndFlush(entity);
        }
        jdbc.update("UPDATE policy SET lifecycle_status='ARCHIVED',archived_at=CURRENT_TIMESTAMP WHERE external_id=?",PREFIX+3);
        jdbc.update("UPDATE policy SET lifecycle_status='EXPIRED' WHERE external_id=?",PREFIX+4);
    }

    @Test void categoriesUseExactlyTheSearchableStorageValuesWithoutPublicPolicyCache() throws Exception {
        List<String> expected=jdbc.queryForList("SELECT DISTINCT category FROM policy WHERE lifecycle_status='ACTIVE' ORDER BY category",String.class);
        var response=mvc.perform(get("/api/v1/policies/categories")).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(mapper.readValue(response.getContentAsString(),new TypeReference<List<String>>(){})).isEqualTo(expected);
        assertThat(catalog.findCategories()).isEqualTo(expected).contains("분야계약-A","분야계약-B")
                .doesNotContain("분야계약-비공개3","분야계약-비공개4");
    }

    @Test void everyCategoryHasMatchingCountAndCorrectFirstAndClampedLastPage() throws Exception {
        for(String category:catalog.findCategories()) {
            long count=jdbc.queryForObject("SELECT count(*) FROM policy WHERE lifecycle_status='ACTIVE' AND category=?",Long.class,category);
            for(int page:List.of(0,99999)) {
                JsonNode result=mapper.readTree(mvc.perform(get("/api/v1/policies/search")
                        .param("category",category).param("page",String.valueOf(page)).param("size","3"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
                assertThat(result.path("totalElements").asLong()).isEqualTo(count);
                assertThat(result.path("page").asInt()).isEqualTo(page==0?0:(int)((count-1)/3));
                result.path("content").forEach(row->assertThat(row.path("category").asText()).isEqualTo(category));
            }
        }
    }

    @Test void categoriesComposeWithAllOtherFiltersAndSortsWithoutDroppingUnknownRulePolicies() throws Exception {
        for(String sort:List.of("relevance","recent","deadline","name")) {
            var response=mvc.perform(get("/api/v1/policies/search").param("category","분야계약-A")
                    .param("q","분야계약시험").param("provider",PROVIDER).param("region","SEOUL")
                    .param("age","29").param("employment","EMPLOYED").param("householdType","SINGLE")
                    .param("openOnly","true").param("sort",sort).param("size","1").param("page","1"))
                    .andExpect(status().isOk()).andReturn().getResponse();
            JsonNode result=mapper.readTree(response.getContentAsString());
            assertThat(result.path("totalElements").asLong()).isEqualTo(2);
            assertThat(result.path("content").size()).isEqualTo(1);
            assertThat(result.path("page").asInt()).isEqualTo(1);
        }
        var missing=mapper.readTree(mvc.perform(get("/api/v1/policies/search").param("category","존재하지 않는 분야")
                .param("page","99999")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(missing.path("totalElements").asLong()).isZero();
        assertThat(missing.path("page").asInt()).isZero();
    }
}
