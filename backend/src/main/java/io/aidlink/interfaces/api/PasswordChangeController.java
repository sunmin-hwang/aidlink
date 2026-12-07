package io.aidlink.interfaces.api;

import io.aidlink.security.VersionedUser;
import io.aidlink.user.application.PasswordResetService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class PasswordChangeController {
    private final ObjectProvider<PasswordResetService> services;

    public PasswordChangeController(ObjectProvider<PasswordResetService> services) {
        this.services = services;
    }

    public record ChangeRequest(@NotBlank @Email @Size(max = 320) String email,
                                @NotBlank @Size(max = 72) String currentPassword,
                                @NotBlank @Size(min = 8, max = 72) String newPassword) { }

    @PostMapping("/api/v1/me/password-change")
    public ResponseEntity<Void> change(@AuthenticationPrincipal VersionedUser user, HttpServletRequest request,
            @Valid @RequestBody ChangeRequest body) {
        if (user == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "다시 로그인해 주세요.");
        }
        var service = services.getIfAvailable();
        if (service == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "비밀번호 변경을 아직 이용할 수 없습니다.");
        }

        service.change(user.userId(), user.credentialVersion(), body.email(), body.currentPassword(),
                body.newPassword(), request.getRemoteAddr());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
