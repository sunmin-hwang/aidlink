package io.aidlink.policy.domain;

public enum PolicyAnalysisStatus {
    RAW,
    AI_PARSED,
    AUTO_VALIDATED,
    HUMAN_VERIFIED,
    REVIEW_REQUIRED;

    public boolean verifiedForEligibility() {
        return this == HUMAN_VERIFIED || this == AUTO_VALIDATED;
    }
}

