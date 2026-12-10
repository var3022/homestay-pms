package com.homestay.pms_backend.config;

import com.homestay.pms_backend.service.PublicBookingQuoteSigner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;
import java.time.Clock;

/**
 * No signing credentials or hold endpoint are active by default.
 * Production must supply a strong, independently managed signing secret.
 */
@Configuration
public class PublicBookingHoldConfig {

    @Bean
    @ConditionalOnProperty(prefix = "public.booking", name = "holds-enabled", havingValue = "true")
    public PublicBookingQuoteSigner publicBookingQuoteSigner(
            @Value("${public.booking.quote-signing-secret:}") String signingSecret) {
        return new PublicBookingQuoteSigner(signingSecret.getBytes(StandardCharsets.UTF_8),
                Clock.systemUTC());
    }
}
