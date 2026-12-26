package com.jiakao.ydt.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * SPEC-02A FR-2A-11 / §14.2 / AC-2A-13:
 * Verifies CORS denies cross-origin when APP_CORS_ALLOWED_ORIGINS is empty (never "*")
 * and only permits explicitly configured origins with allowCredentials=false.
 */
class CorsWhitelistSecurityTest {

    @Test
    void emptyAllowedOriginsRejectsCrossOriginInsteadOfWildcard() {
        SecurityConfig config = new SecurityConfig(mock(JwtAuthFilter.class), new ObjectMapper(), "");
        CorsConfigurationSource source = config.corsConfigurationSource();
        CorsConfiguration cors = source.getCorsConfiguration(new MockHttpServletRequest("GET", "/schools/public/list"));

        assertThat(cors).isNotNull();
        assertThat(cors.getAllowCredentials()).isFalse();
        assertThat(cors.getAllowedOriginPatterns()).isNullOrEmpty();
        assertThat(cors.getAllowedOrigins()).isEmpty();
        assertThat(cors.checkOrigin("https://evil.example.com")).isNull();
    }

    @Test
    void explicitOriginWhitelistAllowsOnlyListedOrigins() {
        SecurityConfig config = new SecurityConfig(
                mock(JwtAuthFilter.class), new ObjectMapper(),
                "https://app.example.com, https://admin.example.com");
        CorsConfigurationSource source = config.corsConfigurationSource();
        CorsConfiguration cors = source.getCorsConfiguration(new MockHttpServletRequest("GET", "/schools/public/list"));

        assertThat(cors).isNotNull();
        assertThat(cors.getAllowCredentials()).isFalse();
        assertThat(cors.checkOrigin("https://app.example.com")).isEqualTo("https://app.example.com");
        assertThat(cors.checkOrigin("https://admin.example.com")).isEqualTo("https://admin.example.com");
        assertThat(cors.checkOrigin("https://evil.example.com")).isNull();
    }

    @Test
    void corsAllowsPatchMethodForConversationSettingsAndFeedbackResolve() {
        SecurityConfig config = new SecurityConfig(
                mock(JwtAuthFilter.class), new ObjectMapper(),
                "http://localhost:5173");
        CorsConfigurationSource source = config.corsConfigurationSource();
        CorsConfiguration cors = source.getCorsConfiguration(new MockHttpServletRequest("PATCH", "/chat/conversations/5/settings"));

        assertThat(cors).isNotNull();
        assertThat(cors.getAllowedMethods()).contains("PATCH");
        assertThat(cors.checkHttpMethod(HttpMethod.PATCH)).contains(HttpMethod.PATCH);
    }
}
