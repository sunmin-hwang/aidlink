package io.aidlink.interfaces.api;

import io.aidlink.security.VersionedUser;
import io.aidlink.user.application.AccountLifecycleService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.Map;

@RestController
public class AccountLifecycleController {
    private final ObjectProvider<AccountLifecycleService> services;
    public AccountLifecycleController(ObjectProvider<AccountLifecycleService> services){this.services=services;}
    public record Withdrawal(@NotBlank @Size(max=72) String password,@AssertTrue boolean acknowledged) { }
    public record RecoveryLogin(@NotBlank @Email @Size(max=320) String email,@NotBlank @Size(max=72) String password) { }
    public record Restore(@NotBlank @Size(max=64) String proof,@AssertTrue boolean restore) { }
    @PostMapping("/api/v1/me/withdrawal")
    public ResponseEntity<Map<String,Instant>> withdraw(Authentication auth,HttpServletRequest request,@Valid @RequestBody Withdrawal body) {
        if(!(auth.getPrincipal() instanceof VersionedUser user)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"다시 로그인해 주세요.");
        Instant due=service().withdraw(user.userId(),user.credentialVersion(),body.password(),body.acknowledged(),request.getRemoteAddr());
        var session=request.getSession(false);if(session!=null) session.invalidate();SecurityContextHolder.clearContext();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("deletionDueAt",due));
    }
    @PostMapping("/api/v1/auth/recovery/authenticate")
    public ResponseEntity<AccountLifecycleService.Recovery> authenticate(HttpServletRequest request,@Valid @RequestBody RecoveryLogin body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service().authenticateRecovery(
                body.email(),body.password(),request.getSession(true).getId(),request.getRemoteAddr()));
    }
    @PostMapping("/api/v1/auth/recovery/restore")
    public ResponseEntity<Void> restore(HttpServletRequest request,@Valid @RequestBody Restore body) {
        service().restore(body.proof(),request.getSession(true).getId(),body.restore(),request.getRemoteAddr());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
    private AccountLifecycleService service(){var service=services.getIfAvailable();if(service==null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"계정 복구를 아직 이용할 수 없습니다.");return service;}
}
