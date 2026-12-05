package io.aidlink.policy.link;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.io.IOException;
import java.util.*;
import org.jsoup.Connection;
import static org.mockito.Mockito.*;

import static io.aidlink.policy.link.LinkCheckResult.Status.*;
import static org.assertj.core.api.Assertions.assertThat;

class PolicyLinkInspectorTest {
    @Test
    void redirectsAreRevalidatedAndHomePagesNeverCountAsPolicyContent() throws Exception {
        var inspector = new FakeInspector();
        inspector.pages.put("https://official.go.kr/start", response(302,"/detail", ""));
        inspector.pages.put("https://official.go.kr/detail", response(200,null,"<h1>청년 월세 지원</h1><p>지원대상 청년 신청방법 방문</p>"));
        assertThat(inspector.inspect("https://official.go.kr/start","청년 월세 지원").status()).isEqualTo(CONTENT_MATCH);
        assertThat(inspector.requested).containsExactly("https://official.go.kr/start","https://official.go.kr/detail");
        inspector.requested.clear();
        inspector.pages.put("https://official.go.kr/start",response(302,"http://127.0.0.1/private", ""));
        assertThat(inspector.inspect("https://official.go.kr/start","청년 월세 지원").status()).isEqualTo(BLOCKED_URL);
        assertThat(inspector.requested).containsExactly("https://official.go.kr/start");
        inspector.pages.put("https://official.go.kr/start",response(302,"/", ""));
        inspector.pages.put("https://official.go.kr/",response(200,null,"<h1>기관 홈페이지</h1><p>전체 서비스 검색</p>"));
        assertThat(inspector.inspect("https://official.go.kr/start","청년 월세 지원").status()).isEqualTo(OTHER_PAGE);
        inspector.pages.put("https://official.go.kr/start",response(302,"/start", ""));
        inspector.requested.clear();
        assertThat(inspector.inspect("https://official.go.kr/start","청년 월세 지원").status()).isEqualTo(OTHER_PAGE);
        assertThat(inspector.requested).hasSize(5);
    }

    @Test
    void timeoutsAndNonHtmlDocumentsRemainFailuresOrManualReviewCandidates() throws Exception {
        var inspector=new FakeInspector();
        assertThat(inspector.inspect("https://official.go.kr/timeout","청년 월세 지원").status()).isEqualTo(CONNECTION_FAILED);
        var pdf=response(200,null,"");when(pdf.contentType()).thenReturn("application/pdf");
        inspector.pages.put("https://official.go.kr/pdf",pdf);
        assertThat(inspector.inspect("https://official.go.kr/pdf","청년 월세 지원").status()).isEqualTo(OTHER_PAGE);
    }

    private static Connection.Response response(int status,String location,String html) throws IOException {
        var response=mock(Connection.Response.class);
        when(response.statusCode()).thenReturn(status);when(response.header("Location")).thenReturn(location);
        when(response.contentType()).thenReturn("text/html");when(response.parse()).thenReturn(Jsoup.parse(html));
        return response;
    }
    private static class FakeInspector extends PolicyLinkInspector {
        final Map<String,Connection.Response> pages=new HashMap<>();
        final List<String> requested=new ArrayList<>();
        @Override boolean allowedDestination(URI uri) {return "official.go.kr".equals(uri.getHost());}
        @Override Connection.Response fetchPage(String url) throws IOException {
            requested.add(url);
            if(!pages.containsKey(url)) throw new java.net.SocketTimeoutException();
            return pages.get(url);
        }
    }
    @Test
    void successCodeAloneDoesNotProvePolicyContent() {
        assertThat(classify(200, "<title>혜택 모아보기</title><p>전체 혜택 검색</p>" )).isEqualTo(OTHER_PAGE);
        assertThat(classify(200, "<p>요청하신 페이지를 찾을 수 없습니다</p>" )).isEqualTo(ERROR_PAGE);
        assertThat(classify(200, "<p>서비스 점검 중입니다</p>" )).isEqualTo(MAINTENANCE);
        assertThat(classify(503, "<p>시스템 점검</p>" )).isEqualTo(MAINTENANCE);
    }

    @Test void educationBookingGuideRequiresSpecificHeadingAndTarget() {
        String name = "고령운전자 교통안전교육 서비스 제공";
        String url = "https://agency.or.kr/booking";
        assertThat(PolicyLinkInspector.classify(url, 200, Jsoup.parse("<main><h3>고령운전자 교통안전교육 예약 이용안내</h3>"
                + "<p>교통안전교육 대상자</p><h4>예약 안내</h4></main>"), name).status()).isEqualTo(CONTENT_MATCH);
        assertThat(PolicyLinkInspector.classify(url, 200, Jsoup.parse("<nav><h3>고령운전자 교통안전교육</h3></nav>"
                + "<main><h3>전체 교육 예약</h3><p>교육 대상자·예약 안내</p></main>"), name).status()).isEqualTo(OTHER_PAGE);
    }

    @Test void namedVoucherGuideRequiresBothPurchaseLimitAndSalesLocation() {
        String name = "지역사랑상품권(서산사랑상품권)";
        assertThat(PolicyLinkInspector.classify("https://agency.or.kr/detail", 200,
                Jsoup.parse("<h2>서산사랑상품권 안내</h2><h3>구매한도</h3><h3>상품권 판매장소</h3>"), name).status())
                .isEqualTo(CONTENT_MATCH);
        assertThat(PolicyLinkInspector.classify("https://agency.or.kr/detail", 200,
                Jsoup.parse("<nav><h2>서산사랑상품권</h2></nav><main>다른 상품 구매한도·판매장소</main>"), name).status())
                .isEqualTo(OTHER_PAGE);
    }
    @Test void weatherAndHiddenSiteWidgetsDoNotReplaceTheActualPolicyBody() {
        assertThat(classify(200,"<aside>미세먼지 점검중</aside><div id='contents'><h1>청년 월세 지원</h1><p>지원대상 청년 신청방법 방문</p></div><div hidden>서비스 점검</div>"))
            .isEqualTo(CONTENT_MATCH);
        assertThat(classify(200,"<main><h1>시스템 점검</h1><p>서비스 이용 불가</p></main>"))
            .isEqualTo(MAINTENANCE);
    }
    @Test void targetAndReceptionProcedureHeadingsAreSupportedTogether() {
        assertThat(PolicyLinkInspector.classify("https://agency.or.kr/detail",200,Jsoup.parse("<h1>치매조기 검진사업</h1><h2>대상자</h2><p>보건소 접수 및 검진 절차</p>"),"치매조기검진사업").status())
            .isEqualTo(CONTENT_MATCH);
        assertThat(PolicyLinkInspector.classify("https://agency.or.kr/detail",200,Jsoup.parse("<h1>치매조기 검진사업</h1><h2>대상자</h2>"),"치매조기검진사업").status())
            .isEqualTo(OTHER_PAGE);
    }

    @Test
    void requiresNameAndApplicationOrSupportContentOutsideNavigationAndScripts() {
        assertThat(classify(200, "<h1>청년 월세 지원</h1><p>지원대상: 청년. 신청방법: 방문 접수</p>" )).isEqualTo(CONTENT_MATCH);
        assertThat(classify(200, "<h1>청년 월세 지원</h1>" )).isEqualTo(OTHER_PAGE);
        assertThat(classify(200, "<nav>청년 월세 지원 신청방법</nav><p>다른 정책</p>" )).isEqualTo(OTHER_PAGE);
        assertThat(classify(200, "<script>청년 월세 지원 신청방법</script>" )).isEqualTo(OTHER_PAGE);
        assertThat(classify(404, "<h1>청년 월세 지원</h1><p>신청방법: 방문</p>" )).isEqualTo(ERROR_PAGE);
    }

    @Test
    void blocksRetiredDeepLinksAndInternalAddressesWithoutRequestingThem() throws Exception {
        var inspector = new PolicyLinkInspector();
        assertThat(inspector.inspect("https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl?svcId=X", "청년 월세 지원").status()).isEqualTo(BLOCKED_URL);
        for (String value : new String[]{"http://127.0.0.1", "http://169.254.169.254/latest/meta-data", "http://localhost", "https://example.com", "file:///etc/passwd", "https://www.gov.kr:8080/a", "https://user:pass@www.gov.kr/a"}) {
            assertThat(PolicyLinkInspector.safeDestination(URI.create(value))).as(value).isFalse();
        }
    }

    private LinkCheckResult.Status classify(int code, String html) {
        return PolicyLinkInspector.classify("https://example.go.kr/policy", code, Jsoup.parse(html), "청년 월세 지원").status();
    }
}
