package io.aidlink.policy.link;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class Gov24BrowserReceiptsTest {
    @Test
    void requiresRecentPolicySpecificRenderedBody() {
        var now = Instant.parse("2026-12-06T12:00:00Z");
        String url = "https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl/?svcSeq=1&bnefType=all&svcId=A";
        var receipt = new Gov24BrowserReceipts.Receipt("GOV24:A", url, "지원 정책", "제공기관",
                now.minusSeconds(600), "a".repeat(64), 200, "지원 대상", "지원 내용", "방문 신청", "상시");
        assertThat(receipt.matches("GOV24:A", url, "지원 정책", "제공기관", now)).isTrue();
        assertThat(receipt.matches("GOV24:B", url, "지원 정책", "제공기관", now)).isFalse();
        assertThat(receipt.matches("GOV24:A", url.replace("svcSeq=1", "svcSeq=2"), "지원 정책", "제공기관", now)).isFalse();
        assertThat(receipt.matches("GOV24:A", url, "지원 정책", "다른 기관", now)).isFalse();
        assertThat(receipt.matches("GOV24:A", url, "지원 정책", "제공기관", now.plusSeconds(86400))).isFalse();
    }
}
