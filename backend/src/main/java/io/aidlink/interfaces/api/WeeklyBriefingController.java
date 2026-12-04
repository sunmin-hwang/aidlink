package io.aidlink.interfaces.api;

import io.aidlink.briefing.application.WeeklyBriefingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.time.LocalTime;

@RestController
@Profile("postgres")
@RequestMapping("/api/v1/me/briefing-schedule")
public class WeeklyBriefingController {
    private final WeeklyBriefingService service;
    public WeeklyBriefingController(WeeklyBriefingService service) { this.service=service; }
    public record Request(@NotNull Boolean enabled,@NotNull @Min(1) @Max(7) Integer weekday,
                          @NotNull LocalTime time,@NotNull Boolean emailEnabled) { }
    @GetMapping
    public ResponseEntity<WeeklyBriefingService.Settings> get(Authentication auth) { return response(service.get(auth.getName())); }
    @PutMapping
    public ResponseEntity<WeeklyBriefingService.Settings> save(Authentication auth,@Valid @RequestBody Request value) {
        return response(service.save(auth.getName(),value.enabled(),value.weekday(),value.time(),value.emailEnabled()));
    }
    private <T> ResponseEntity<T> response(T body) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body); }
}
