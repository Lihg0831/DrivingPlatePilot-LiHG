package com.jiakao.ydt.ai;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class AiRequestContextFilterTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void propagatesAValidatedRequestIdDuringAnAiRequestAndClearsItAfterward() throws Exception {
        AiRequestContextFilter filter = new AiRequestContextFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/ai/chat");
        request.setContextPath("/api");
        request.addHeader("X-Request-Id", "client-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (ServletRequest servletRequest, ServletResponse servletResponse) ->
                assertThat(MDC.get(AiRequestContextFilter.REQUEST_ID_KEY)).isEqualTo("client-123");

        filter.doFilter(request, response, chain);

        assertThat(response.getHeader("X-Request-Id")).isEqualTo("client-123");
        assertThat(MDC.get(AiRequestContextFilter.REQUEST_ID_KEY)).isNull();
    }

    @Test
    void replacesAnUnsafeRequestIdWithAServerGeneratedIdentifier() throws Exception {
        AiRequestContextFilter filter = new AiRequestContextFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/ai/chat");
        request.setContextPath("/api");
        request.addHeader("X-Request-Id", "bad\nrequest");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] observed = new String[1];
        FilterChain chain = (servletRequest, servletResponse) ->
                observed[0] = MDC.get(AiRequestContextFilter.REQUEST_ID_KEY);

        filter.doFilter(request, response, chain);

        assertThat(observed[0]).isNotBlank().doesNotContain("\n");
        assertThat(response.getHeader("X-Request-Id")).isEqualTo(observed[0]);
    }
}
