package io.aidlink.briefing.application;

import io.aidlink.eligibility.domain.EligibilityStatus;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.*;
import org.springframework.stereotype.Component;
import java.awt.Color;
import java.io.*;
import java.util.*;
import java.util.List;

@Component
public class BriefingPdfRenderer {
    private static final Color INK=new Color(31,65,84), MUTED=new Color(88,110,123), BLUE=new Color(49,93,117),
        PALE=new Color(234,244,249), LINE=new Color(213,229,237), CHECK=new Color(245,249,251),
        GREEN=new Color(225,242,233), AMBER=new Color(255,242,214);
    public byte[] render(PersonalBriefingService.Report report) {
        if(report.content()==null) throw new IllegalStateException("완료된 브리핑만 PDF로 받을 수 있습니다.");
        try(var doc=new PDDocument();var fontStream=getClass().getResourceAsStream("/fonts/NanumGothic-Regular.ttf");var fallbackStream=getClass().getResourceAsStream("/fonts/AidlinkCJKFallback-Regular.ttf");var brandStream=getClass().getResourceAsStream("/fonts/AidlinkBrand-Bold.ttf");var out=new ByteArrayOutputStream()) {
            if(fontStream==null||fallbackStream==null||brandStream==null) throw new IOException("PDF font is missing");
            var writer=new Writer(doc,PDType0Font.load(doc,fontStream),PDType0Font.load(doc,fallbackStream),PDType0Font.load(doc,brandStream),report.content().evaluationDate().toString());
            writer.summary(report.content());
            int number=0;
            for(var item:report.content().items()) writer.card(item,++number);
            writer.finish();doc.getDocumentInformation().setTitle("AIDLINK 맞춤 정책 브리핑");doc.getDocumentInformation().setCreator("AIDLINK");
            doc.save(out);return out.toByteArray();
        } catch(IOException exception) {throw new IllegalStateException("PDF를 생성하지 못했습니다. 잠시 후 다시 시도해 주세요.",exception);}
    }
    private static String status(EligibilityStatus value) {
        return switch (value) {
            case ELIGIBLE -> "조건 충족 가능성";
            case NEAR_MISS -> "부족 조건 확인";
            case UNKNOWN -> "추가 확인 필요";
            case NOT_ELIGIBLE -> "현재 신청 어려움";
        };
    }
    private static Color tone(EligibilityStatus value) {
        return switch (value) { case ELIGIBLE -> GREEN; case NEAR_MISS -> AMBER; case UNKNOWN -> PALE; case NOT_ELIGIBLE -> LINE; };
    }
    private record Row(String text,float size,float height,Color color,Color background,String uri) { }
    private static final class Writer {
        static final float M=44,W=PDRectangle.A4.getWidth()-M*2,BOTTOM=58,CARD_WIDTH=W-36;
        final PDDocument doc;final PDType0Font font,fallback;final String date;final Map<Integer,PDType0Font> glyphFonts=new HashMap<>();
        final PDType0Font brandFont;
        PDPage page;PDPageContentStream stream;float y;
        Writer(PDDocument doc,PDType0Font font,PDType0Font fallback,PDType0Font brandFont,String date)throws IOException {this.doc=doc;this.font=font;this.fallback=fallback;this.brandFont=brandFont;this.date=date;newPage(false);}
        void newPage(boolean report)throws IOException {
            if(stream!=null)stream.close();page=new PDPage(PDRectangle.A4);doc.addPage(page);stream=new PDPageContentStream(doc,page);
            y=PDRectangle.A4.getHeight()-M;
            if(report) {brand(M,y,11,BLUE);draw("정책 살펴보기  /  "+date,M+W-190,y,9,MUTED);rect(M,y-14,W,1,LINE);y-=34;}
        }
        void brand(float x,float baseline,float size,Color color)throws IOException {
            stream.saveGraphicsState();
            float scale=size/13f;
            // The same chain mark as Navigation.tsx, expressed as PDF vector strokes.
            stream.transform(new Matrix(scale,0,0,-scale,x-8*scale,baseline+24*scale));
            stream.setStrokingColor(color);stream.setLineWidth(2.7f);stream.setLineCapStyle(1);stream.setLineJoinStyle(1);
            stream.moveTo(13,9.5f);stream.lineTo(10.5f,12);
            stream.curveTo(8.346f,14.154f,8.346f,17.646f,10.5f,19.8f);
            stream.curveTo(12.654f,21.954f,16.146f,21.954f,18.3f,19.8f);stream.lineTo(20.7f,17.4f);
            stream.moveTo(19,22.5f);stream.lineTo(21.5f,20);
            stream.curveTo(23.654f,17.846f,23.654f,14.354f,21.5f,12.2f);
            stream.curveTo(19.346f,10.046f,15.854f,10.046f,13.7f,12.2f);stream.lineTo(11.3f,14.6f);
            stream.moveTo(12.5f,19.5f);stream.lineTo(19.5f,12.5f);stream.stroke();
            stream.restoreGraphicsState();
            stream.saveGraphicsState();stream.beginText();stream.setFont(brandFont,size);stream.setCharacterSpacing(.15f);
            stream.setNonStrokingColor(color);stream.newLineAtOffset(x+24*scale,baseline);stream.showText("AIDLINK");
            stream.endText();stream.restoreGraphicsState();
        }
        void rect(float x,float top,float width,float height,Color fill)throws IOException {stream.setNonStrokingColor(fill);stream.addRect(x,top-height,width,height);stream.fill();}
        void draw(String raw,float x,float baseline,float size,Color color)throws IOException {
            stream.beginText();stream.setNonStrokingColor(color);stream.newLineAtOffset(x,baseline);
            PDType0Font active=null;var run=new StringBuilder();
            for(int cp:clean(raw).codePoints().toArray()) {
                var selected=glyphFont(cp);
                if(selected!=active){if(!run.isEmpty()){stream.showText(run.toString());run.setLength(0);}active=selected;stream.setFont(active,size);}
                run.appendCodePoint(cp);
            }
            if(!run.isEmpty())stream.showText(run.toString());stream.endText();
        }
        List<String> wrap(String raw,float size,float width)throws IOException {
            var result=new ArrayList<String>();
            for(String paragraph:clean(raw).split("\\R",-1)) {
                StringBuilder line=new StringBuilder();
                for(int cp:paragraph.codePoints().toArray()) {
                    var ch=new String(Character.toChars(cp));
                    if(textWidth(line+ch,size)>width&&!line.isEmpty()) {
                        int open=line.lastIndexOf("(");
                        if(cp==')'&&open>0&&textWidth(line.substring(open)+ch,size)<width*.6f) {
                            // Keep a short closing date clause with its opening parenthesis.
                            String clause=line.substring(open);result.add(line.substring(0,open).stripTrailing());line.setLength(0);line.append(clause);
                        } else {result.add(line.toString());line.setLength(0);}
                    }
                    line.append(ch);
                }
                result.add(line.toString());
            }
            return result;
        }
        float paragraph(String text,float x,float top,float size,float width,Color color)throws IOException {
            for(var line:wrap(text,size,width)){if(top-size*1.55f<BOTTOM){newPage(true);top=y;}draw(line,x,top-size,size,color);top-=size*1.55f;}return top;
        }
        void summary(BriefingContent content)throws IOException {
            rect(M,y,W,142,BLUE);brand(M+24,y-30,13,Color.WHITE);
            draw("맞춤 정책 브리핑",M+24,y-77,28,Color.WHITE);
            draw("평가 기준일 "+date+"   |   "+region(content.regionCode()),M+24,y-112,10,Color.WHITE);y-=166;
            draw("이번 브리핑",M,y,14,INK);draw("수록 "+content.items().size()+"건 / 검토 "+content.evaluatedCount()+"건",M+W-165,y,10,MUTED);y-=20;
            var statuses = List.of(EligibilityStatus.ELIGIBLE, EligibilityStatus.NEAR_MISS,
                    EligibilityStatus.UNKNOWN, EligibilityStatus.NOT_ELIGIBLE);
            float tile = (W - 10 * (statuses.size() - 1)) / statuses.size();
            for (int i = 0; i < statuses.size(); i++) {
                var state = statuses.get(i);
                long count = content.items().stream().filter(item -> item.status() == state).count();
                float x = M + i * (tile + 10);
                rect(x, y, tile, 80, tone(state));
                draw(String.valueOf(count), x + 12, y - 34, 25, INK);
                draw(status(state), x + 12, y - 62, 10, INK);
            }
            y -= 108;
            if(content.items().isEmpty()) {
                y=paragraph("이번 브리핑에 담을 정책이 없습니다.",M,y,16,W,INK)-12;
                y=paragraph("프로필을 확인하거나 정책 검색에서 다른 지원을 살펴보세요.",M,y,11,W,MUTED)-20;
            } else {
                draw("먼저 확인할 정책",M,y,14,INK);y-=22;
                int n=0;
                for(var item:content.items().subList(0,Math.min(5,content.items().size()))) {
                    var titles=wrap(item.name(),11,W-165);float height=Math.max(52,Math.min(2,titles.size())*17+19);
                    rect(M,y,W,height,n%2==0?CHECK:Color.WHITE);draw(String.format("%02d",++n),M+12,y-24,11,BLUE);
                    for(int j=0;j<Math.min(2,titles.size());j++)draw(titles.get(j)+(j==1&&titles.size()>2?" …":""),M+42,y-22-j*17,11,INK);
                    draw(status(item.status()),M+W-115,y-23,9,MUTED);y-=height;
                }
                y-=24;
            }
            String guidance=content.guidance().replace("판정 결과와 조건 정리 상태를 우선하고, 같은 그룹에서는 마감이 가까운 순서로 정리합니다.","").replace("  "," ").strip();
            y=paragraph(guidance,M,y,10,W,MUTED)-12;
            if(content.candidateLimitReached())y=paragraph("일부 정책을 검토한 결과입니다. 정책 검색에서 더 확인할 수 있습니다.",M,y,10,W,MUTED);
            if(!content.items().isEmpty())newPage(true);
        }
        void add(List<Row> rows,String raw,float size,Color color,Color background,String uri)throws IOException {
            for(String line:wrap(raw,size,CARD_WIDTH))rows.add(new Row(line,size,size*1.55f,color,background,uri));
        }
        void gap(List<Row> rows,float height){rows.add(new Row("",0,height,INK,null,null));}
        void section(List<Row> rows,String heading,List<String> lines)throws IOException {
            if (lines.isEmpty()) return;
            add(rows,heading,10,BLUE,null,null);
            for (String line : lines) add(rows,line,10,INK,null,null);
            gap(rows,12);
        }
        boolean hasText(String value) {return value != null && !value.isBlank();}

        boolean hasSourceInfo(String value) {return hasText(value) && !value.strip().equals("정보 없음");}

        void card(BriefingContent.Item item,int number)throws IOException {
            var rows=new ArrayList<Row>();
            add(rows,String.format("%02d",number)+"  "+item.category()+"   |   "+status(item.status()),10,INK,tone(item.status()),null);gap(rows,12);
            add(rows,item.name(),17,INK,null,null);gap(rows,7);add(rows,item.provider(),10,MUTED,null,null);gap(rows,13);
            var details = item.applicationDetails();
            if (details == null) {
                add(rows,item.reason().replace("현재 구조화된 자격조건","확인된 자격조건"),10.5f,INK,null,null);gap(rows,12);
            } else {
                if (hasSourceInfo(details.support())) section(rows,"지원 내용",List.of(details.support().strip()));
                var reasons = new ArrayList<>(details.selectionSignals());
                if (!details.matches().isEmpty()) {
                    reasons.add("저장한 프로필로 충족을 확인한 조건");
                    details.matches().forEach(match -> reasons.add("- " + match));
                }
                if (reasons.isEmpty() && details.changes().isEmpty()) {
                    reasons.add("저장한 프로필을 기준으로 검토했습니다. 아래에서 공식 지원 대상과 확인할 조건을 살펴보세요.");
                }
                section(rows,"브리핑에 포함된 이유",reasons);
                section(rows,"최근 7일에 확인한 변경",details.changes());
                if (hasSourceInfo(details.target())) section(rows,"공식 지원 대상",
                        List.of(details.target().strip().replaceFirst("^지원대상\\s*:\\s*", "")));
            }
            var checks = details == null ? item.checkConditions() : item.checkConditions().stream()
                    .filter(check -> !BriefingGenerator.UNKNOWN_APPLICATION_DATES.equals(check))
                    .toList();
            if(!checks.isEmpty()) {
                add(rows,"확인할 조건",10,BLUE,CHECK,null);
                for(String check:checks)add(rows,"- "+check.replace("자격조건의 구조화·검증이 충분하지 않습니다.","자격조건을 추가로 확인해야 합니다."),10,INK,CHECK,null);
                gap(rows,12);
            }
            var period=item.applicationPeriod();
            if(period==null)period=new io.aidlink.policy.period.PublicApplicationPeriod(io.aidlink.policy.period.ApplicationWindow.Kind.UNKNOWN,null,null,null,null,null,null,false);
            String dates=item.applicationStart()==null&&item.applicationEnd()==null
                ?period.kind().name().equals("YEAR_ROUND")?"상시 접수 (공식 원문 확인)":"확인 필요"
                :Objects.toString(item.applicationStart(),"시작일 확인 필요")+" ~ "+Objects.toString(item.applicationEnd(),"종료일 확인 필요");
            if (details != null && dates.equals("확인 필요")) dates = "접수 시작일·종료일은 기관 확인 필요";
            add(rows,"신청 기간  "+dates,10,INK,null,null);
            if(period.startTime()!=null||period.endTime()!=null)add(rows,"접수 시각  "+Objects.toString(period.startTime(),"미확인")+" ~ "+Objects.toString(period.endTime(),"미확인")+" (한국시간)",10,INK,null,null);
            if(period.sourceText()!=null&&!period.sourceText().isBlank())add(rows,"원문 일정  "+period.sourceText(),9,MUTED,null,null);
            if(period.reviewRequired())add(rows,"변경된 신청기간의 재확인이 필요합니다.",10,INK,AMBER,null);
            gap(rows,14);
            if (details != null) {
                String method = details.method();
                if (hasSourceInfo(method) && hasText(period.sourceText())) {
                    // The source normalizer also includes the deadline in its application instructions.
                    String repeatedDeadline = "신청기한: " + period.sourceText().strip();
                    method = String.join("\n",method.lines().filter(line -> !line.strip().equals(repeatedDeadline)).toList());
                }
                section(rows,"신청 방법",List.of(hasSourceInfo(method) ? method.strip()
                        : "공식 원문 또는 담당 기관에서 접수 방법을 확인해 주세요."));
                section(rows,"제출 서류·준비물",List.of(hasSourceInfo(details.documents()) ? details.documents().strip()
                        : "수집한 공고에 서류 안내가 없습니다. 신청 전에 담당 기관에 확인해 주세요."));
            }
            link(rows,"정책 원문 보기",item.sourceUrl());link(rows,"신청·기관 안내",item.applicationUrl());
            float full=rowsHeight(rows)+36;
            if(full<=PDRectangle.A4.getHeight()-M-34-BOTTOM&&y-full<BOTTOM)newPage(true);
            int start=0;
            while(start<rows.size()) {
                boolean continued=start>0;float header=continued?29:0;
                float available=y-BOTTOM-36-header;
                if(available<50){newPage(true);continue;}
                int end=start;float height=0;
                while(end<rows.size()&&height+rows.get(end).height()<=available){height+=rows.get(end).height();end++;}
                // Keep a trailing heading with at least the next text line when splitting an oversized card.
                if(end<rows.size()&&end>start+1&&rows.get(end-1).text().equals("확인할 조건")){end--;height-=rows.get(end).height();}
                if(end==start){newPage(true);continue;}
                float top=y,total=height+36+header;
                stream.setStrokingColor(LINE);stream.setLineWidth(.8f);stream.addRect(M,top-total,W,total);stream.stroke();rect(M,top,W,3,BLUE);
                y-=18;
                if(continued){draw(String.format("정책 %02d 이어서",number),M+18,y-10,10,BLUE);y-=29;}
                for(var row:rows.subList(start,end)) {
                    if(row.background()!=null)rect(M+12,y+2,W-24,row.height(),row.background());
                    if(row.size()>0){draw(row.text(),M+18,y-row.size(),row.size(),row.color());if(row.uri()!=null)annotation(row.text(),M+18,y-row.size(),row.size(),row.uri());}
                    y-=row.height();
                }
                y=top-total-18;start=end;if(start<rows.size())newPage(true);
            }
        }
        float rowsHeight(List<Row> rows){float total=0;for(var row:rows)total+=row.height();return total;}
        void link(List<Row> rows,String label,String raw)throws IOException {
            String safe=io.aidlink.policy.application.PublicPolicyLink.usableUrl(raw);
            add(rows,safe.isEmpty()?label+": 링크 확인 필요":label+"  >",10,safe.isEmpty()?MUTED:BLUE,null,safe.isEmpty()?null:safe);
        }
        void annotation(String text,float x,float baseline,float size,String url)throws IOException {
            var link=new PDAnnotationLink();link.setRectangle(new PDRectangle(x,baseline-3,textWidth(clean(text),size),size+9));
            var border=new PDBorderStyleDictionary();border.setWidth(0);link.setBorderStyle(border);var action=new PDActionURI();action.setURI(url);link.setAction(action);page.getAnnotations().add(link);
        }
        PDType0Font glyphFont(int cp)throws IOException {
            if(glyphFonts.containsKey(cp))return glyphFonts.get(cp);
            String ch=new String(Character.toChars(cp));
            for(var candidate:new PDType0Font[]{font,fallback})try{candidate.encode(ch);glyphFonts.put(cp,candidate);return candidate;}catch(IllegalArgumentException unsupported){/* Try the CJK fallback. */}
            return null;
        }
        float textWidth(String value,float size)throws IOException {
            float total=0;for(int cp:value.codePoints().toArray()){var selected=glyphFont(cp);total+=selected.getStringWidth(new String(Character.toChars(cp)))/1000*size;}return total;
        }
        String clean(String raw)throws IOException {
            StringBuilder value=new StringBuilder();
            for(int cp:Objects.toString(raw,"").codePoints().toArray()) {
                if(cp=='\n'){value.append('\n');continue;}if(Character.isISOControl(cp)){value.append(' ');continue;}
                if(glyphFont(cp)!=null)value.appendCodePoint(cp);else value.append('?');
            }
            return value.toString();
        }
        String region(String code){if(code==null)return "저장한 프로필 기준";return switch(code){case "SEOUL"->"서울특별시";case "BUSAN"->"부산광역시";case "GYEONGGI"->"경기도";default->"저장한 지역 기준";};}
        void finish()throws IOException {
            stream.close();stream=null;
            for(int i=0;i<doc.getNumberOfPages();i++)try(var footer=new PDPageContentStream(doc,doc.getPage(i),PDPageContentStream.AppendMode.APPEND,true)) {
                footer.setNonStrokingColor(LINE);footer.addRect(M,42,W,1);footer.fill();footer.beginText();footer.setFont(font,8);footer.setNonStrokingColor(MUTED);footer.newLineAtOffset(M,27);footer.showText("AIDLINK  |  최종 자격과 일정은 공식 기관에서 확인하세요.");footer.endText();
                footer.beginText();footer.setFont(font,8);footer.newLineAtOffset(M+W-45,27);footer.showText((i+1)+" / "+doc.getNumberOfPages());footer.endText();
            }
        }
    }
}
