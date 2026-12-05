package io.aidlink.policy.link;

import org.jsoup.Jsoup;
import org.jsoup.Connection;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.net.URI;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OfficialLinkExplorerTest {
    static class Http extends PolicyLinkInspector {
        Map<String,String> pages=new HashMap<>();Map<String,String> redirects=new HashMap<>();List<String> requested=new ArrayList<>();
        @Override boolean allowedDestination(URI uri){return "agency.or.kr".equals(uri.getHost());}
        @Override Connection.Response fetchPage(String url)throws IOException {
            requested.add(url);if(!pages.containsKey(url)&&!redirects.containsKey(url))throw new IOException();
            var response=mock(Connection.Response.class);when(response.statusCode()).thenReturn(redirects.containsKey(url)?302:200);
            when(response.header("Location")).thenReturn(redirects.get(url));when(response.contentType()).thenReturn("text/html");
            when(response.parse()).thenAnswer(i->Jsoup.parse(pages.getOrDefault(url,""),url));return response;
        }
    }
    static OfficialLinkExplorer explorer(Http http){return new OfficialLinkExplorer(http){@Override void pause(){}};}
    static OfficialLinkExplorer.Target target(){return new OfficialLinkExplorer.Target("청년 월세 지원","시험기관","GOV24:ABCD1234");}
    @Test void discoversPolicyLinksByTitleAndIdentifierAndPreservesQueryEvidence() {
        var http=new Http();String root="https://agency.or.kr/",url=root+"detail?id=ABCD1234&v=a%2Fb";
        http.pages.put(root,"<title>시험기관</title><a href='/detail?id=ABCD1234&amp;v=a%2Fb#top'>청년 월세 지원</a><a href='/detail?id=ABCD1234&amp;v=a%2Fb&amp;'>청년 월세 지원</a><a href='https://other.or.kr/detail'>청년 월세 지원</a>");
        http.pages.put(url,"<h1>청년 월세 지원</h1><p>지원대상 청년 신청방법 방문 접수</p>");
        var result=explorer(http).explore(target(),List.of(root,root));
        assertThat(http.requested).containsExactly(root,url);
        assertThat(result.candidates()).hasSize(1);var c=result.candidates().getFirst();
        assertThat(c.url()).isEqualTo(url);assertThat(c.discoveredFrom()).isEqualTo(root);
        assertThat(c.check().status()).isEqualTo(LinkCheckResult.Status.CONTENT_MATCH);
        assertThat(c.excerpt()).contains("지원대상");assertThat(c.bodyHash()).hasSize(64);
    }
    @Test void privateRedirectAndHomepage200NeverProduceMatchingPolicyContent() {
        var http=new Http();String root="https://agency.or.kr/";
        http.pages.put(root,"<title>시험기관</title><h1>기관 홈페이지</h1><a href='/wrong'>청년 월세 지원</a><p>지원대상 및 신청방법 전체 서비스 목록</p>");
        http.redirects.put(root+"wrong","http://127.0.0.1/private");
        var result=explorer(http).explore(target(),List.of(root));
        assertThat(result.candidates()).allMatch(c->c.check().status()!=LinkCheckResult.Status.CONTENT_MATCH);
        assertThat(http.requested).doesNotContain("http://127.0.0.1/private");
        assertThat(result.visits()).anyMatch(v->v.status().equals("BLOCKED_URL"));
    }
    @Test void requestBudgetCountsRedirectsAndDuplicatesAndLimitsCandidateExpansion() {
        var http=new Http();String root="https://agency.or.kr/";var html=new StringBuilder("<title>기관</title>");
        for(int i=0;i<20;i++){String url=root+"policy/"+i;html.append("<a href='").append(url).append("'>청년 월세 지원 ").append(i).append("</a>");http.pages.put(url,"<h1>청년 월세 지원</h1><p>지원대상 및 신청방법</p>");}
        http.pages.put(root,html.toString());var result=explorer(http).explore(target(),List.of(root));
        assertThat(http.requested).hasSize(OfficialLinkExplorer.MAX_REQUESTS).doesNotHaveDuplicates();assertThat(result.limited()).isTrue();
    }
    @Test void listHeadingAndMaintenanceOrFailureStayUnconfirmedAndRecheckDoesNotCrawlLinks() {
        var http=new Http();String url="https://agency.or.kr/detail";
        http.pages.put(url,"<h1>사업 목록</h1><a href='/other'>청년 월세 지원</a><p>청년 월세 지원 신청방법</p>");
        assertThat(explorer(http).recheck(target(),url).candidates().getFirst().check().status()).isEqualTo(LinkCheckResult.Status.OTHER_PAGE);
        assertThat(http.requested).containsExactly(url);
        http.pages.put(url,"<p>서비스 점검 중</p>");
        assertThat(explorer(http).recheck(target(),url).candidates().getFirst().check().status()).isEqualTo(LinkCheckResult.Status.MAINTENANCE);
        http.pages.clear();assertThat(explorer(http).recheck(target(),url).candidates().getFirst().check().status()).isEqualTo(LinkCheckResult.Status.CONNECTION_FAILED);
    }
}
