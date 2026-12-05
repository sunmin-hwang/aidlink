package io.aidlink.interfaces.api;

import io.aidlink.security.LoginAttemptLimiter;
import io.aidlink.user.application.UserAccountOperations;
import io.aidlink.user.application.SignupVerificationService;
import org.springframework.beans.factory.ObjectProvider;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.List;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final UserAccountOperations accounts;
    private final AuthenticationManager authenticationManager;
    private final LoginAttemptLimiter loginAttempts;
    private final boolean registrationEnabled;
    private final ObjectProvider<SignupVerificationService> signup;
    private final SecurityContextRepository securityContextRepository =
            new HttpSessionSecurityContextRepository();

    public AuthController(
            UserAccountOperations accounts,
            AuthenticationManager authenticationManager,
            LoginAttemptLimiter loginAttempts,
            @Value("${aidlink.security.registration-enabled:true}") boolean registrationEnabled,
            ObjectProvider<SignupVerificationService> signup
    ) {
        this.accounts = accounts;
        this.authenticationManager = authenticationManager;
        this.loginAttempts = loginAttempts;
        this.registrationEnabled = registrationEnabled;
        this.signup = signup;
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@Valid @RequestBody RegisterRequest request) {
        if (!registrationEnabled) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "현재 회원가입이 잠시 중단되어 있습니다."));
        }
        verification().register(request.email(), request.password(), request.verificationToken());
        return ResponseEntity.noContent().build();
    }

    public record EmailRequest(@NotBlank @Email @Size(max=320) String email) { }
    public record ConfirmEmailRequest(@NotBlank @Email @Size(max=320) String email,
                                      @NotBlank @Size(max=48) String code) { }

    @PostMapping("/signup-email/request")
    public ResponseEntity<Void> requestSignupEmail(@Valid @RequestBody EmailRequest body, HttpServletRequest request) {
        verification().request(body.email(), request.getRemoteAddr());
        return ResponseEntity.noContent().cacheControl(org.springframework.http.CacheControl.noStore()).build();
    }

    @PostMapping("/signup-email/confirm")
    public ResponseEntity<Map<String,String>> confirmSignupEmail(@Valid @RequestBody ConfirmEmailRequest body) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(Map.of("verificationToken", verification().confirm(body.email(), body.code())));
    }

    private SignupVerificationService verification() {
        if (!registrationEnabled) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "현재 회원가입이 잠시 중단되어 있습니다.");
        var service = signup.getIfAvailable();
        if (service == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이메일 인증 가입이 아직 준비되지 않았습니다.");
        return service;
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        if (!loginAttempts.tryAcquire(httpRequest.getRemoteAddr(), request.email())) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, "60")
                    .cacheControl(CacheControl.noStore())
                    .body(Map.of("message", "로그인 요청이 너무 많습니다. 1분 뒤에 다시 시도해 주세요."));
        }
        Authentication authentication = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(
                        request.email(), request.password()));
        var context = new SecurityContextImpl(authentication);
        SecurityContextHolder.getContextHolderStrategy().setContext(context);
        securityContextRepository.saveContext(context, httpRequest, httpResponse);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of(
                "email", authentication.getName(),
                "roles", roles(authentication)
        ));
    }

    @GetMapping("/me")
    public Map<String, Object> me(Authentication authentication) {
        boolean authenticated = authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
        return Map.of(
                "authenticated", authenticated,
                "email", authenticated ? authentication.getName() : "",
                "roles", authenticated ? roles(authentication) : List.of()
        );
    }

    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("token", token.getToken(), "headerName", token.getHeaderName());
    }

    private static List<String> roles(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(authority -> authority.getAuthority())
                .sorted()
                .toList();
    }
}
