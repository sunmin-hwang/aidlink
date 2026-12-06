package io.aidlink.policy.application;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/** Publication rules shared by policy detail, search and saved-policy responses. */
public final class PublicPolicyLink {
    private static final String GOV24_BENEFIT_PATH = "/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl";
    private static final Pattern GOV24_DETAIL = Pattern.compile(
            "https://plus\\.gov\\.kr" + GOV24_BENEFIT_PATH
                    + "/\\?svcSeq=[0-9]+&bnefType=all&svcId=([A-Za-z0-9]+)");

    private PublicPolicyLink() { }

    // Keep the final, browser-verified form distinct from collected and generic routes.
    public static String government24PolicyId(String url) {
        var match = GOV24_DETAIL.matcher(url == null ? "" : url);
        return match.matches() ? "GOV24:" + match.group(1) : "";
    }

    public static boolean isGovernment24BenefitRoute(String url) {
        if (url == null) return false;
        try {
            URI uri = URI.create(url);
            return "plus.gov.kr".equalsIgnoreCase(uri.getHost()) && uri.getPath().startsWith(GOV24_BENEFIT_PATH);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public static String usableUrl(String value) {
        if (value == null || value.isBlank()) return "";
        try {
            URI uri = URI.create(value.trim());
            String host = uri.getHost();
            if (host == null || uri.getUserInfo() != null
                    || !("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme()))) return "";
            host = host.toLowerCase(Locale.ROOT);
            String path = uri.getPath();
            if ((host.equals("gov.kr") || host.equals("www.gov.kr"))
                    && path.startsWith("/portal/rcvfvrSvc/dtlEx/")) return "";
            if (isGovernment24BenefitRoute(value.trim()) && government24PolicyId(value.trim()).isEmpty()) return "";
            return uri.toString();
        } catch (IllegalArgumentException exception) {
            return "";
        }
    }
}
