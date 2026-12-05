package io.aidlink.interfaces.api;

import io.aidlink.policy.link.PolicyLinkDiscoveryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;
import java.util.*;

@RestController @Profile("postgres")
@RequestMapping("/api/v1/admin/policies/links/{policyId}/discovery")
public class AdminPolicyLinkDiscoveryController {
    private final PolicyLinkDiscoveryService service;
    public AdminPolicyLinkDiscoveryController(PolicyLinkDiscoveryService service){this.service=service;}
    @GetMapping public PolicyLinkDiscoveryService.History history(@PathVariable long policyId){return service.history(policyId);}
    @PostMapping public PolicyLinkDiscoveryService.Run discover(@PathVariable long policyId,Principal principal){return service.discover(policyId,principal.getName());}
    @GetMapping("/{runId}/events") public Map<String,Object> events(@PathVariable long policyId,@PathVariable UUID runId){return service.events(policyId,runId);}
    @PostMapping("/candidates/{candidateId}/check") public PolicyLinkDiscoveryService.Candidate check(@PathVariable long policyId,@PathVariable UUID candidateId,Principal principal){return service.recheck(policyId,candidateId,principal.getName());}
    public record Review(@NotBlank @Size(min=20,max=4000)String evidence){ }
    @PutMapping("/candidates/{candidateId}/approve") public PolicyLinkDiscoveryService.Candidate approve(@PathVariable long policyId,@PathVariable UUID candidateId,@Valid @RequestBody Review request,Principal principal){return service.approve(policyId,candidateId,request.evidence(),principal.getName());}
}
