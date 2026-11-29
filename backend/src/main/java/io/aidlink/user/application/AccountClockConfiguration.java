package io.aidlink.user.application;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AccountClockConfiguration {
    @Bean
    Clock accountClock() { return Clock.systemUTC(); }
}
