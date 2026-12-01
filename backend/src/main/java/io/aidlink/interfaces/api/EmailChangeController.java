package io.aidlink.interfaces.api;

import io.aidlink.security.VersionedUser;
import io.aidlink.user.application.EmailChangeService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/me/email-change")
public class EmailChangeController {
    private final ObjectProvider<EmailChangeService> services;
    public EmailChangeController(ObjectProvider<EmailChangeService> services) {this.services=services;}
    public record Password(@NotBlank @Size(max=72) String password) { }
    public record Send(@NotBlank @Size(max=64) String proof,@NotBlank @Email @Size(max=320) String email) { }
    public record Confirm(@NotBlank @Size(max=64) String proof,@NotBlank @Size(max=6) String code) { }

    @PostMapping("/reauthenticate")
    public ResponseEntity<EmailChangeService.Proof> reauthenticate(Authentication auth,HttpServletRequest request,
                                                                   @Valid @RequestBody Password body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service().reauthenticate(caller(auth,request),body.password(),request.getRemoteAddr()));
    }
    @PostMapping("/request")
    public ResponseEntity<Map<String,Instant>> request(Authentication auth,HttpServletRequest request,@Valid @RequestBody Send body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("expiresAt",
                service().request(caller(auth,request),body.proof(),body.email(),request.getRemoteAddr())));
    }
    @PostMapping("/confirm")
    public ResponseEntity<Void> confirm(Authentication auth,HttpServletRequest request,@Valid @RequestBody Confirm body) {
        service().confirm(caller(auth,request),body.proof(),body.code(),request.getRemoteAddr());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
    private EmailChangeService.Caller caller(Authentication auth,HttpServletRequest request) {
        var session=request.getSession(false);
        if(auth==null || !(auth.getPrincipal() instanceof VersionedUser user) || session==null)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"다시 로그인해 주세요.");
        return new EmailChangeService.Caller(user.userId(),user.credentialVersion(),session.getId());
    }
    private EmailChangeService service() {
        var service=services.getIfAvailable();
        if(service==null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"이메일 변경을 아직 이용할 수 없습니다.");
        return service;
    }
}
