package io.aidlink.policy.link;

import io.aidlink.policy.application.PublicPolicyLink;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Bounded official-site navigation. No external search key, guessed paths or automatic publication. */
@Component
public class OfficialLinkExplorer {
    public static final int MAX_REQUESTS=6;
    private final PolicyLinkInspector http;
    public OfficialLinkExplorer(PolicyLinkInspector http){this.http=http;}
    public record Target(String name,String provider,String externalId) { }
    public record Visit(String url,String status,Integer httpStatus,String reason) { }
    public record Candidate(String url,String discoveredFrom,String anchorText,int score,LinkCheckResult check,
                            String title,String excerpt,String bodyHash) { }
    public record Result(List<Candidate> candidates,List<Visit> visits,int requests,boolean limited) { }
    private record Hint(String url,String from,String anchor,int score) { }
    private record Page(LinkCheckResult check,Document document) { }

    public Result explore(Target target,List<String> seeds) {
        return explore(target,seeds,true);
    }
    public Result recheck(Target target,String url){return explore(target,List.of(url),false);}
    private Result explore(Target target,List<String> seeds,boolean followLinks) {
        var session=new Session(target);
        var hints=new LinkedHashMap<String,Hint>();
        for(String seed:seeds.stream().limit(3).toList()) {
            String url=canonical(seed);if(url.isEmpty())continue;
            var page=session.fetch(url);
            if(page==null)continue;
            if(!home(url))session.add(new Hint(url,url,"수집·검수 출발 주소",0),page);
            if(page.document()==null||!followLinks)continue;
            for(var anchor:page.document().select("a[href]")) {
                String link=canonical(page.document().location().isBlank()?URI.create(page.check().finalUrl()).resolve(anchor.attr("href")).toString():anchor.absUrl("href"));
                if(link.isEmpty()||home(link)||!sameHost(link,page.check().finalUrl()))continue;
                int score=score(target,anchor.text()+" "+link);
                if(score<20)continue;
                var hint=new Hint(link,page.check().finalUrl(),shorten(anchor.text(),300),score);
                hints.merge(link,hint,(a,b)->a.score()>=b.score()?a:b);
            }
        }
        for(var hint:hints.values().stream().sorted(Comparator.comparingInt(Hint::score).reversed().thenComparing(Hint::url)).limit(20).toList()) {
            var page=session.fetch(hint.url());if(page!=null)session.add(hint,page);
        }
        return new Result(List.copyOf(session.candidates.values()),List.copyOf(session.visits),session.requests,session.limited);
    }

    private class Session {
        final Target target;final Map<String,Page> cache=new HashMap<>();
        final Map<String,Candidate> candidates=new LinkedHashMap<>();final List<Visit> visits=new ArrayList<>();
        int requests;boolean limited;
        Session(Target target){this.target=target;}
        Page fetch(String original) {
            if(cache.containsKey(original))return cache.get(original);
            String current=original;
            try {
                for(int redirects=0;redirects<=4;redirects++) {
                    if(PublicPolicyLink.usableUrl(current).isEmpty()||!http.allowedDestination(URI.create(current))) {
                        var blocked=new Page(new LinkCheckResult(LinkCheckResult.Status.BLOCKED_URL,current,null,"허용되지 않은 목적지입니다."),null);
                        visits.add(new Visit(current,"BLOCKED_URL",null,"목적지 검사로 요청 차단"));cache.put(original,blocked);return blocked;
                    }
                    if(cache.containsKey(current)){var page=cache.get(current);cache.put(original,page);return page;}
                    if(requests>=MAX_REQUESTS){limited=true;return null;}
                    if(requests>0)pause();requests++;
                    var response=http.fetchPage(current);int code=response.statusCode();
                    if(code>=300&&code<400) {
                        visits.add(new Visit(current,"REDIRECT",code,"이동 목적지를 다시 검사합니다."));
                        String location=response.header("Location");
                        if(location==null||redirects==4)return failure(original,current,LinkCheckResult.Status.OTHER_PAGE,code,"리다이렉트 한도를 넘거나 이동 주소가 없습니다.");
                        current=canonical(URI.create(current).resolve(location).toString());continue;
                    }
                    String type=response.contentType();
                    if(type==null||!(type.contains("text/html")||type.contains("application/xhtml")))
                        return failure(original,current,code>=400?LinkCheckResult.Status.ERROR_PAGE:LinkCheckResult.Status.OTHER_PAGE,code,"확인 가능한 HTML이 아닙니다.");
                    Document document=response.parse();document.setBaseUri(current);
                    var check=PolicyLinkInspector.classify(current,code,document.clone(),target.name());
                    String heading=document.select("title,h1,h2,h3").text();
                    if(check.status()==LinkCheckResult.Status.CONTENT_MATCH&&(home(current)||score(target,heading)<40))
                        check=new LinkCheckResult(LinkCheckResult.Status.OTHER_PAGE,current,code,"기관 첫 화면·목록과 정책별 본문 제목을 구분해 확인해야 합니다.");
                    var page=new Page(check,document);cache.put(original,page);cache.put(current,page);
                    visits.add(new Visit(current,check.status().name(),code,check.reason()));return page;
                }
            } catch(java.io.IOException|IllegalArgumentException exception) {
                return failure(original,current,LinkCheckResult.Status.CONNECTION_FAILED,null,"연결·주소·응답 문제로 확인하지 못했습니다.");
            }
            return null;
        }
        Page failure(String original,String current,LinkCheckResult.Status status,Integer code,String reason) {
            var page=new Page(new LinkCheckResult(status,current,code,reason),null);cache.put(original,page);
            visits.add(new Visit(current,status.name(),code,reason));return page;
        }
        void add(Hint hint,Page page) {
            var doc=page.document()==null?null:page.document().clone();
            String text=doc==null?"":PolicyLinkInspector.content(doc).text();
            var candidate=new Candidate(hint.url(),hint.from(),hint.anchor(),hint.score(),page.check(),
                doc==null?"":shorten(doc.title(),300),shorten(text,2000),hash(text));
            String key=canonical(page.check().finalUrl());
            candidates.merge(key,candidate,(a,b)->a.score()>=b.score()?a:b);
        }
    }
    void pause(){try{Thread.sleep(250);}catch(InterruptedException exception){Thread.currentThread().interrupt();throw new IllegalStateException("탐색을 중단했습니다.");}}
    static int score(Target target,String text) {
        String normalized=normalize(text);int score=0;
        String name=normalize(target.name());if(!name.isEmpty()&&normalized.contains(name))score+=100;
        var tokens=Arrays.stream(target.name().split("[^\\p{L}\\p{N}]+"))
            .map(OfficialLinkExplorer::normalize).filter(s->s.length()>=2)
            .filter(s->!Set.of("지원","사업","서비스","제공","신청","안내","제도","정책").contains(s)).distinct().toList();
        score+=(int)tokens.stream().filter(normalized::contains).count()*20;
        String external=target.externalId().replaceFirst("^[^:]+:","");
        if(external.length()>=4&&normalized.contains(normalize(external)))score+=100;
        if(!normalize(target.provider()).isEmpty()&&normalized.contains(normalize(target.provider())))score+=5;
        return score;
    }
    static String canonical(String value) {
        try {var uri=URI.create(value.trim()).normalize();String host=uri.getHost();
            if(host==null||uri.getUserInfo()!=null||!("https".equalsIgnoreCase(uri.getScheme())||"http".equalsIgnoreCase(uri.getScheme())))return "";
            String query=uri.getRawQuery()==null?"":Arrays.stream(uri.getRawQuery().split("&")).filter(s->!s.isEmpty()).collect(java.util.stream.Collectors.joining("&"));
            return uri.getScheme().toLowerCase(Locale.ROOT)+"://"+host.toLowerCase(Locale.ROOT)+(uri.getPort()==-1?"":":"+uri.getPort())
                +(uri.getRawPath()==null?"":uri.getRawPath())+(query.isEmpty()?"":"?"+query);
        }catch(Exception exception){return "";}
    }
    static boolean home(String url){var uri=URI.create(url);if(uri.getRawQuery()!=null&&!uri.getRawQuery().isBlank())return false;String path=uri.getPath();return path==null||path.isBlank()||path.equals("/")||path.matches("(?i).*/(index|main|home)(\\.[a-z]+)?/?");}
    static boolean sameHost(String a,String b){return Objects.equals(URI.create(a).getHost(),URI.create(b).getHost());}
    static String normalize(String text){return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");}
    static String shorten(String value,int max){return value.length()<=max?value:value.substring(0,max);}
    static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
}
