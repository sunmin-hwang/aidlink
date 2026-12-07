package io.aidlink.briefing;

import io.aidlink.briefing.application.*;
import io.aidlink.eligibility.domain.EligibilityStatus;
import io.aidlink.policy.domain.PolicyAnalysisStatus;
import io.aidlink.policy.period.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.nio.file.*;
import javax.imageio.ImageIO;
import static org.assertj.core.api.Assertions.*;

class BriefingPdfRendererTest {
    @Test void printsApplicationDetailsAndKeepsLegacyReportsReadable() throws Exception {
        var date = LocalDate.of(2026,12,8);
        var details = new BriefingContent.ApplicationDetails(List.of("만 19세 이상"),
                List.of("AIDLINK 자격 판정 기준 업데이트 · 이전: 수동 확인 / 변경 후: 만 19세 이상"),
                List.of(), "검사를 희망하는 성인", "기초건강검진", "공복 상태로 신분증을 지참하여 보건소 방문", "정보 없음");
        var item = new BriefingContent.Item(1,"검진 안내","보건소","건강",EligibilityStatus.ELIGIBLE,
                PolicyAnalysisStatus.HUMAN_VERIFIED,"기존 추상적인 설명",List.of(),null,null,null,null,
                "https://agency.go.kr/visit",details);
        var legacy = new BriefingContent.Item(2,"예전 정책","기관","건강",EligibilityStatus.UNKNOWN,
                PolicyAnalysisStatus.RAW,"예전 보고서에 저장된 설명",List.of(),null,null,null,null,null);
        var content = new BriefingContent(date,"SEOUL",2,false,"공식 기관에서 확인해 주세요.",List.of(item,legacy));
        var report = new PersonalBriefingService.Report(UUID.randomUUID(),"COMPLETED",Instant.now(),content,null);
        try (var doc = Loader.loadPDF(new BriefingPdfRenderer().render(report))) {
            assertThat(new PDFTextStripper().getText(doc)).contains("저장한 프로필로 충족을 확인한 조건", "만 19세 이상",
                    "이전: 수동 확인", "변경 후: 만 19세 이상", "검사를 희망하는 성인", "보건소 방문",
                    "제출 서류·준비물", "수집한 공고에 서류 안내가 없습니다", "예전 보고서에 저장된 설명")
                    .doesNotContain("기존 추상적인 설명");
            assertThat(doc.getPage(1).getAnnotations()).hasSize(1);
        }
    }

    @Test void embedsKoreanFontWrapsLongTextAndUrlsAndPaginates() throws Exception {
        var items=new ArrayList<BriefingContent.Item>();
        for(int i=1;i<=20;i++) items.add(new BriefingContent.Item(i,
                "청년 주거안정 지원 "+i+" 限 - 긴 한글 제목과 여러 조건이 포함된 맞춤 정책 브리핑",
                "공식 제공기관","주거",EligibilityStatus.UNKNOWN,PolicyAnalysisStatus.RAW,
                "추가 확인이 필요한 정책입니다. ".repeat(9),List.of("가구 소득과 거주 조건 확인 필요","한글 외 기호 처리도 확인합니다: 😀"),
                LocalDate.of(2026,11,1),LocalDate.of(2026,12,31),
                new PublicApplicationPeriod(ApplicationWindow.Kind.FIXED,"2026년 11월 1일부터 12월 31일까지",LocalTime.of(9,0),LocalTime.of(18,0),"API",null,null,false),
                "https://agency.go.kr/policy/"+"long-path-".repeat(16)+i,"javascript:alert(1)"));
        var content=new BriefingContent(LocalDate.of(2026,11,26),"SEOUL",125,true,
                "저장한 프로필 기준입니다. 최종 자격은 공식 기관에서 확인해 주세요.",items);
        byte[] bytes=new BriefingPdfRenderer().render(new PersonalBriefingService.Report(UUID.randomUUID(),"COMPLETED",Instant.now(),content,null));
        var output=Path.of("build/briefing-pdf"); Files.createDirectories(output);
        Files.write(output.resolve("briefing-layout.pdf"),bytes);
        try(var doc=Loader.loadPDF(bytes)) {
            assertThat(doc.getNumberOfPages()).isGreaterThan(2);
            String text=new PDFTextStripper().getText(doc);
            assertThat(text).contains("청년 주거안정 지원 1", "청년 주거안정 지원 20", "가구 소득과 거주 조건 확인 필요", "18:00", "限");
            assertThat(text).doesNotContain("javascript:");
            int links=0;
            for(var page:doc.getPages()) {
                links+=page.getAnnotations().size();
                for(var name:page.getResources().getFontNames()) assertThat(page.getResources().getFont(name).isEmbedded()).isTrue();
            }
            assertThat(links).isEqualTo(20);
            var renderer=new PDFRenderer(doc);
            for(int index=0;index<doc.getNumberOfPages();index++)
                ImageIO.write(renderer.renderImageWithDPI(index,110),"PNG",output.resolve("page-"+(index+1)+".png").toFile());
        }
    }

    @Test void keepsNormalCardsTogetherAndSplitsOversizedCardsWithoutLosingConditions() throws Exception {
        var period=new PublicApplicationPeriod(ApplicationWindow.Kind.YEAR_ROUND,"연중 상시 접수",null,null,"API",null,null,false);
        var items=new ArrayList<BriefingContent.Item>();
        for(int i=1;i<=3;i++)items.add(new BriefingContent.Item(i,"일반 정책 "+i,"공식기관","주거",EligibilityStatus.ELIGIBLE,PolicyAnalysisStatus.RAW,
            "저장한 조건과 비교한 결과입니다.",List.of("정책별 마지막 조건 "+i),null,null,period,"https://agency.go.kr/policy/"+i,"https://agency.go.kr/apply/"+i));
        var checks=new ArrayList<String>();for(int i=1;i<=100;i++)checks.add("확인 조건 "+i+": 신청 대상과 소득 기준, 거주 요건을 공식 안내에서 확인해 주세요.");
        items.add(new BriefingContent.Item(4,"아주 긴 정책의 모든 조건","공식기관","생활",EligibilityStatus.UNKNOWN,PolicyAnalysisStatus.RAW,
            "빠짐없이 확인할 조건입니다.",checks,null,null,period,null,null));
        var content=new BriefingContent(LocalDate.of(2026,12,4),"SEOUL",100,false,"추천은 최종 자격을 보장하지 않습니다.",items);
        byte[] bytes=new BriefingPdfRenderer().render(new PersonalBriefingService.Report(UUID.randomUUID(),"COMPLETED",Instant.now(),content,null));
        var output=Path.of("build/briefing-pdf");Files.createDirectories(output);Files.write(output.resolve("card-boundaries.pdf"),bytes);
        try(var doc=Loader.loadPDF(bytes)) {
            var stripper=new PDFTextStripper();var texts=new ArrayList<String>();
            for(int i=1;i<=doc.getNumberOfPages();i++){stripper.setStartPage(i);stripper.setEndPage(i);texts.add(stripper.getText(doc));}
            for(int i=1;i<=3;i++){final int index=i;assertThat(texts.stream().filter(t->t.contains("일반 정책 "+index)&&t.contains("정책별 마지막 조건 "+index)).count()).isEqualTo(1);}
            stripper.setStartPage(1);stripper.setEndPage(doc.getNumberOfPages());String text=stripper.getText(doc);
            for(int i=1;i<=100;i++)assertThat(text).contains("확인 조건 "+i+":");
            assertThat(text).contains("정책 04 이어서","100:");
            var renderer=new PDFRenderer(doc);for(int i=0;i<doc.getNumberOfPages();i++)ImageIO.write(renderer.renderImageWithDPI(i,85),"PNG",output.resolve("boundary-"+(i+1)+".png").toFile());
        }
    }

    @Test void keepsClosingDateClauseAndHanjaTogether() throws Exception {
        String name="국유재산 사용부담 완화를 위한 사용료 경감 지원(2026.12.31 限)";
        var item=new BriefingContent.Item(1,name,"공식기관","생활안정",EligibilityStatus.UNKNOWN,PolicyAnalysisStatus.RAW,"확인 필요",List.of(),null,null,
            new PublicApplicationPeriod(ApplicationWindow.Kind.YEAR_ROUND,null,null,null,"API",null,null,false),null,null);
        var content=new BriefingContent(LocalDate.of(2026,12,4),"SEOUL",1,false,"공식 안내를 확인하세요.",List.of(item));
        try(var doc=Loader.loadPDF(new BriefingPdfRenderer().render(new PersonalBriefingService.Report(UUID.randomUUID(),"COMPLETED",Instant.now(),content,null)))) {
            var stripper=new PDFTextStripper();stripper.setStartPage(2);String text=stripper.getText(doc);
            assertThat(text).contains("(2026.12.31 限)").doesNotContainPattern("\\R\\)\\s*\\R");
        }
    }

    @Test void handlesEmptyReportAndRefusesFailedReport() throws Exception {
        var content=new BriefingContent(LocalDate.of(2026,11,26),null,0,false,"공식 원문 확인",List.of());
        var renderer=new BriefingPdfRenderer();
        try(var doc=Loader.loadPDF(renderer.render(new PersonalBriefingService.Report(UUID.randomUUID(),"COMPLETED",Instant.now(),content,null)))) {
            assertThat(new PDFTextStripper().getText(doc)).contains("이번 브리핑에 담을 정책이 없습니다.");
            var output=Path.of("build/briefing-pdf");Files.createDirectories(output);doc.save(output.resolve("empty.pdf").toFile());
            ImageIO.write(new PDFRenderer(doc).renderImageWithDPI(0,85),"PNG",output.resolve("empty.png").toFile());
        }
        assertThatThrownBy(()->renderer.render(new PersonalBriefingService.Report(UUID.randomUUID(),"FAILED",Instant.now(),null,"실패")))
                .isInstanceOf(IllegalStateException.class);
    }
}
