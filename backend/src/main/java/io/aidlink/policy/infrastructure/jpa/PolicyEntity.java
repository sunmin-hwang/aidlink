package io.aidlink.policy.infrastructure.jpa;

import io.aidlink.policy.application.PublicPolicyLink;
import io.aidlink.policy.domain.PolicyAnalysisStatus;
import io.aidlink.policy.domain.PolicyLifecycleStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Embedded;
import io.aidlink.policy.period.PolicySchedule;
import io.aidlink.policy.period.ApplicationWindow;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

@Entity
@Table(name = "policy")
public class PolicyEntity {

    @Embedded
    private PolicySchedule schedule = new PolicySchedule();

    private static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Seoul");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "external_id", nullable = false, unique = true, length = 160)
    private String externalId;

    @Column(nullable = false, length = 300)
    private String name;

    @Column(nullable = false, length = 200)
    private String provider;

    @Column(nullable = false, length = 80)
    private String category;

    @Column(name = "region_code", nullable = false, length = 40)
    private String regionCode;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Column(name = "target_description", nullable = false, columnDefinition = "text")
    private String targetDescription;

    @Column(name = "support_content", nullable = false, columnDefinition = "text")
    private String supportContent;

    @Column(name = "application_start")
    private LocalDate applicationStart;

    @Column(name = "application_end")
    private LocalDate applicationEnd;

    @Column(name = "application_method", nullable = false, columnDefinition = "text")
    private String applicationMethod;

    @Column(name = "required_documents", nullable = false, columnDefinition = "text")
    private String requiredDocuments;

    @Column(name = "application_url", nullable = false, columnDefinition = "text")
    private String applicationUrl;

    @Column(name = "source_url", nullable = false, columnDefinition = "text")
    private String sourceUrl;

    @Column(name = "verified_source_url")
    private String verifiedSourceUrl;

    @Column(name = "source_link_verified_at")
    private Instant sourceLinkVerifiedAt;

    @Column(name = "source_link_published_usable", nullable = false)
    private boolean sourceLinkPublishedUsable = true;

    @Enumerated(EnumType.STRING)
    @Column(name = "analysis_status", nullable = false, length = 40)
    private PolicyAnalysisStatus analysisStatus;

    @Column(name = "source_updated_at")
    private Instant sourceUpdatedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "lifecycle_status", nullable = false, length = 40)
    private PolicyLifecycleStatus lifecycleStatus = PolicyLifecycleStatus.ACTIVE;

    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Column(name = "missed_collection_count", nullable = false)
    private int missedCollectionCount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToOne(mappedBy = "policy", fetch = FetchType.LAZY)
    private PolicyRuleEntity rule;

    protected PolicyEntity() {
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public PolicyEntity(
            String externalId,
            String name,
            String provider,
            String category,
            String regionCode,
            String description,
            String targetDescription,
            String supportContent,
            LocalDate applicationStart,
            LocalDate applicationEnd,
            String applicationMethod,
            String requiredDocuments,
            String applicationUrl,
            String sourceUrl,
            PolicyAnalysisStatus analysisStatus,
            Instant sourceUpdatedAt
    ) {
        this.externalId = externalId;
        this.analysisStatus = analysisStatus;
        updateFromSource(
                name, provider, category, regionCode, description, targetDescription,
                supportContent, applicationStart, applicationEnd, applicationMethod,
                requiredDocuments, applicationUrl, sourceUrl, sourceUpdatedAt
        );
    }

    public boolean updateFromSource(
            String name,
            String provider,
            String category,
            String regionCode,
            String description,
            String targetDescription,
            String supportContent,
            LocalDate applicationStart,
            LocalDate applicationEnd,
            String applicationMethod,
            String requiredDocuments,
            String applicationUrl,
            String sourceUrl,
            Instant sourceUpdatedAt
    ) {
        PolicySchedule.SourceUpdate period = schedule.source(applicationMethod, applicationStart, applicationEnd);
        boolean changed = period.changed()
                || !Objects.equals(this.name, name)
                || !Objects.equals(this.provider, provider)
                || !Objects.equals(this.category, category)
                || !Objects.equals(this.regionCode, regionCode)
                || !Objects.equals(this.description, description)
                || !Objects.equals(this.targetDescription, targetDescription)
                || !Objects.equals(this.supportContent, supportContent)
                || !Objects.equals(this.applicationMethod, applicationMethod)
                || !Objects.equals(this.requiredDocuments, requiredDocuments)
                || !Objects.equals(this.applicationUrl, applicationUrl)
                || !Objects.equals(this.sourceUrl, sourceUrl);
        this.name = name;
        this.provider = provider;
        this.category = category;
        this.regionCode = regionCode;
        this.description = description;
        this.targetDescription = targetDescription;
        this.supportContent = supportContent;
        ApplicationWindow window = period.window();
        this.applicationStart = window.start();
        this.applicationEnd = window.end();
        this.applicationMethod = applicationMethod;
        this.requiredDocuments = requiredDocuments;
        this.applicationUrl = applicationUrl;
        this.sourceUrl = sourceUrl;
        this.sourceUpdatedAt = sourceUpdatedAt;
        refreshPeriodLifecycle();
        return changed;
    }

    public boolean markSeen(Instant seenAt) {
        PolicyLifecycleStatus previous = lifecycleStatus;
        lastSeenAt = seenAt;
        missedCollectionCount = 0;
        if (lifecycleStatus != PolicyLifecycleStatus.ARCHIVED) {
            lifecycleStatus = statusFromApplicationEnd();
        }
        return previous != lifecycleStatus;
    }

    public boolean markMissed(int sourceRemovedThreshold) {
        if (sourceRemovedThreshold < 2) {
            throw new IllegalArgumentException("sourceRemovedThreshold must be at least 2");
        }
        if (lifecycleStatus == PolicyLifecycleStatus.ARCHIVED) {
            return false;
        }
        PolicyLifecycleStatus previous = lifecycleStatus;
        missedCollectionCount++;
        lifecycleStatus = missedCollectionCount >= sourceRemovedThreshold
                ? PolicyLifecycleStatus.SOURCE_REMOVED
                : statusFromApplicationEnd();
        return previous != lifecycleStatus;
    }

    public void archive() {
        lifecycleStatus = PolicyLifecycleStatus.ARCHIVED;
        archivedAt = Instant.now();
    }

    public void restore() {
        missedCollectionCount = 0;
        archivedAt = null;
        lifecycleStatus = statusFromApplicationEnd();
    }

    private PolicyLifecycleStatus statusFromApplicationEnd() {
        return schedule.window(applicationStart, applicationEnd).expired(java.time.LocalDateTime.now(SERVICE_ZONE))
                ? PolicyLifecycleStatus.EXPIRED
                : PolicyLifecycleStatus.ACTIVE;
    }

    public void verifyPeriod(String text, String url, String evidence, String reviewer) {
        ApplicationWindow window = schedule.verify(text, url, evidence, reviewer, Instant.now());
        applicationStart = window.start(); applicationEnd = window.end();
        refreshPeriodLifecycle();
    }

    private void refreshPeriodLifecycle() {
        if (lifecycleStatus == PolicyLifecycleStatus.ACTIVE || lifecycleStatus == PolicyLifecycleStatus.EXPIRED) {
            lifecycleStatus = statusFromApplicationEnd();
        }
    }

    public PolicySchedule getSchedule() { return schedule; }
    public String getVerifiedSourceUrl() { return verifiedSourceUrl; }

    public Long getId() {
        return id;
    }

    public void markAiParsed() {
        this.analysisStatus = analysisStatus == PolicyAnalysisStatus.RAW
                ? PolicyAnalysisStatus.AI_PARSED
                : analysisStatus == PolicyAnalysisStatus.AI_PARSED
                ? PolicyAnalysisStatus.AI_PARSED
                : PolicyAnalysisStatus.REVIEW_REQUIRED;
    }

    public void markAutoValidated() {
        if (analysisStatus == PolicyAnalysisStatus.AI_PARSED) {
            this.analysisStatus = PolicyAnalysisStatus.AUTO_VALIDATED;
        }
    }

    public void markReviewRequired() {
        this.analysisStatus = PolicyAnalysisStatus.REVIEW_REQUIRED;
    }

    public void markHumanVerified() {
        this.analysisStatus = PolicyAnalysisStatus.HUMAN_VERIFIED;
    }

    public String getExternalId() {
        return externalId;
    }

    public String getName() {
        return name;
    }

    public String getProvider() {
        return provider;
    }

    public String getCategory() {
        return category;
    }

    public String getRegionCode() {
        return regionCode;
    }

    public String getDescription() {
        return description;
    }

    public String getTargetDescription() {
        return targetDescription;
    }

    public String getSupportContent() {
        return supportContent;
    }

    public LocalDate getApplicationStart() {
        return applicationStart;
    }

    public LocalDate getApplicationEnd() {
        return applicationEnd;
    }

    public String getApplicationMethod() {
        return applicationMethod;
    }

    public String getRequiredDocuments() {
        return requiredDocuments;
    }

    public String getApplicationUrl() {
        if (applicationUrl.equals(sourceUrl)) return getSourceUrl();
        return PublicPolicyLink.isGovernment24BenefitRoute(applicationUrl)
                ? "" : applicationUrl;
    }

    public String getSourceUrl() {
        if (!sourceLinkPublishedUsable) {
            return "";
        }
        if (verifiedSourceUrl != null) {
            if (PublicPolicyLink.isGovernment24BenefitRoute(verifiedSourceUrl)
                    && !externalId.equals(PublicPolicyLink.government24PolicyId(verifiedSourceUrl))) {
                return "";
            }
            return verifiedSourceUrl;
        }
        return PublicPolicyLink.isGovernment24BenefitRoute(sourceUrl) ? "" : sourceUrl;
    }

    public Instant getSourceUpdatedAt() {
        return sourceUpdatedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public PolicyAnalysisStatus getAnalysisStatus() {
        return analysisStatus;
    }

    public PolicyLifecycleStatus getLifecycleStatus() {
        return lifecycleStatus;
    }

    public Instant getLastSeenAt() {
        return lastSeenAt;
    }

    public Instant getArchivedAt() {
        return archivedAt;
    }

    public int getMissedCollectionCount() {
        return missedCollectionCount;
    }

    public PolicyRuleEntity getRule() {
        return rule;
    }
}

