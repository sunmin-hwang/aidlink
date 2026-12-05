package io.aidlink.policy.link;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component @Profile("postgres")
@ConditionalOnProperty(name="aidlink.links.discovery.scheduling-enabled",havingValue="true")
public class PolicyLinkDiscoveryScheduler {
    private final PolicyLinkDiscoveryService service;private final int batch;
    public PolicyLinkDiscoveryScheduler(PolicyLinkDiscoveryService service,@Value("${aidlink.links.discovery.batch-size:1}")int batch){this.service=service;this.batch=batch;}
    @Scheduled(cron="${aidlink.links.discovery.cron:0 15 * * * *}",zone="Asia/Seoul")
    public void discover(){service.discoverDue(batch);}
}
