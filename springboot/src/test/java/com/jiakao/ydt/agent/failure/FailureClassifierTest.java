package com.jiakao.ydt.agent.failure;

import com.jiakao.ydt.agent.graph.runtime.AgentGraphGuardrail;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.AgentProviderFailureException;
import com.jiakao.ydt.agent.graph.runtime.DeadlineExceededException;
import com.jiakao.ydt.agent.graph.runtime.GraphRoutingException;
import com.jiakao.ydt.agent.graph.runtime.GuardrailTripException;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.scope.ScopeUnavailableException;
import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.SQLSyntaxErrorException;
import java.time.Duration;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-06 T6-2 (FR-06-04, AC-06-03) TDD tests for unified {@link FailureClassifier}.
 */
class FailureClassifierTest {

    @Test
    void coversAllElevenFailureCategories() {
        assertThat(FailureCategory.values()).containsExactlyInAnyOrder(
                FailureCategory.INPUT_INVALID,
                FailureCategory.SCOPE_UNAVAILABLE,
                FailureCategory.PROVIDER_AUTH,
                FailureCategory.PROVIDER_TIMEOUT,
                FailureCategory.PROVIDER_RATE_LIMIT,
                FailureCategory.GUARDRAIL_TRIPPED,
                FailureCategory.DEADLINE_EXCEEDED,
                FailureCategory.TOOL_REJECTED,
                FailureCategory.VERIFICATION_FAILED,
                FailureCategory.PERSISTENCE_FAILED,
                FailureCategory.INTERNAL
        );

        assertThat(FailureClassifier.classify(new IllegalArgumentException("bad arg")).category())
                .isEqualTo(FailureCategory.INPUT_INVALID);
        assertThat(FailureClassifier.classify(new BusinessException(400, "invalid param")).category())
                .isEqualTo(FailureCategory.INPUT_INVALID);

        assertThat(FailureClassifier.classify(new ScopeUnavailableException("missing scope")).category())
                .isEqualTo(FailureCategory.SCOPE_UNAVAILABLE);
        assertThat(FailureClassifier.classify(new BusinessException(401, "unauth")).category())
                .isEqualTo(FailureCategory.SCOPE_UNAVAILABLE);
        assertThat(FailureClassifier.classify(new BusinessException(403, "forbidden")).category())
                .isEqualTo(FailureCategory.SCOPE_UNAVAILABLE);

        assertThat(FailureClassifier.classify(httpStatus(401)).category())
                .isEqualTo(FailureCategory.PROVIDER_AUTH);
        assertThat(FailureClassifier.classify(httpStatus(403)).category())
                .isEqualTo(FailureCategory.PROVIDER_AUTH);
        assertThat(FailureClassifier.classify(new NonTransientAiException("401 Unauthorized")).category())
                .isEqualTo(FailureCategory.PROVIDER_AUTH);
        assertThat(FailureClassifier.classify(new AgentProviderFailureException("author", "401 InvalidApiKey")).category())
                .isEqualTo(FailureCategory.PROVIDER_AUTH);

        assertThat(FailureClassifier.classify(new SocketTimeoutException("read timed out")).category())
                .isEqualTo(FailureCategory.PROVIDER_TIMEOUT);
        assertThat(FailureClassifier.classify(new HttpTimeoutException("request timed out")).category())
                .isEqualTo(FailureCategory.PROVIDER_TIMEOUT);
        assertThat(FailureClassifier.classify(new TimeoutException("timed out")).category())
                .isEqualTo(FailureCategory.PROVIDER_TIMEOUT);
        assertThat(FailureClassifier.classify(httpStatus(504)).category())
                .isEqualTo(FailureCategory.PROVIDER_TIMEOUT);

        assertThat(FailureClassifier.classify(httpStatus(429)).category())
                .isEqualTo(FailureCategory.PROVIDER_RATE_LIMIT);
        assertThat(FailureClassifier.classify(new TransientAiException("429 Too Many Requests")).category())
                .isEqualTo(FailureCategory.PROVIDER_RATE_LIMIT);

        assertThat(FailureClassifier.classify(
                        new GuardrailTripException("g", AgentGraphGuardrail.MAX_ROUNDS, "sup", "limit"))
                .category()).isEqualTo(FailureCategory.GUARDRAIL_TRIPPED);

        assertThat(FailureClassifier.classify(
                        new DeadlineExceededException("g", "author", Duration.ofMillis(200), Duration.ofSeconds(1)))
                .category()).isEqualTo(FailureCategory.DEADLINE_EXCEEDED);
        assertThat(FailureClassifier.classify(new BusinessException(504, "timeout")).category())
                .isEqualTo(FailureCategory.DEADLINE_EXCEEDED);

        assertThat(FailureClassifier.classify(new SecurityException("tool denied")).category())
                .isEqualTo(FailureCategory.TOOL_REJECTED);
        assertThat(FailureClassifier.classify(new BusinessException(502, "tool error")).category())
                .isEqualTo(FailureCategory.TOOL_REJECTED);

        assertThat(FailureClassifier.classifyReasonCode("DELIVERY_FACT_CONSTRAINT").category())
                .isEqualTo(FailureCategory.VERIFICATION_FAILED);
        assertThat(FailureClassifier.classifyReasonCode("FORMATTER_FAILURE").category())
                .isEqualTo(FailureCategory.VERIFICATION_FAILED);

        assertThat(FailureClassifier.classify(
                        new BadSqlGrammarException("q", "SELECT 1", new SQLSyntaxErrorException("bad")))
                .category()).isEqualTo(FailureCategory.PERSISTENCE_FAILED);
        assertThat(FailureClassifier.classify(new QueryTimeoutException("redis timeout")).category())
                .isEqualTo(FailureCategory.PERSISTENCE_FAILED);
        assertThat(FailureClassifier.classify(new SQLException("db error")).category())
                .isEqualTo(FailureCategory.PERSISTENCE_FAILED);

        assertThat(FailureClassifier.classify(new IllegalStateException("unexpected")).category())
                .isEqualTo(FailureCategory.INTERNAL);
        assertThat(FailureClassifier.classify(null).category())
                .isEqualTo(FailureCategory.INTERNAL);
    }

    @Test
    void neverMapsAuthOrScopeOrSecurityErrorsToNoData() {
        Throwable[] authAndScopeErrors = new Throwable[]{
                new SecurityException("role tool forbidden"),
                new ScopeUnavailableException("no coach profile"),
                new BusinessException(401, "unauthorized"),
                new BusinessException(403, "forbidden"),
                httpStatus(401),
                httpStatus(403),
                new NonTransientAiException("403 Forbidden"),
                new AgentProviderFailureException("author", "401 Unauthorized")
        };

        for (Throwable ex : authAndScopeErrors) {
            ClassifiedFailure classified = FailureClassifier.classify(ex);
            assertThat(classified.category()).isIn(
                    FailureCategory.TOOL_REJECTED,
                    FailureCategory.SCOPE_UNAVAILABLE,
                    FailureCategory.PROVIDER_AUTH);
            assertThat(classified.runErrorCode()).doesNotContain("NO_DATA");
            assertThat(classified.spanErrorCategory()).doesNotContain("NO_DATA");
            assertThat(classified.userMessage()).doesNotContain("NO_DATA").doesNotContain("无数据");
        }
    }

    @Test
    void walksCauseChainUpTo16AndIsCycleSafe() {
        // 1. Cycle A -> B -> A must terminate cleanly without StackOverflow or infinite loop
        RuntimeException a = new RuntimeException("outer");
        RuntimeException b = new RuntimeException("inner", a);
        a.initCause(b);

        ClassifiedFailure cycleResult = FailureClassifier.classify(a);
        assertThat(cycleResult.category()).isEqualTo(FailureCategory.INTERNAL);
        assertThat(cycleResult.graphKind()).isNotBlank();

        // 2. Self-cause exception (via overridden getCause)
        RuntimeException self = new RuntimeException("self") {
            @Override
            public synchronized Throwable getCause() {
                return this;
            }
        };
        assertThat(FailureClassifier.classify(self).category()).isEqualTo(FailureCategory.INTERNAL);

        // 3. Depth <= 16 finds target
        Throwable chainWithin16 = new ScopeUnavailableException("deep scope");
        for (int i = 0; i < 14; i++) {
            chainWithin16 = new RuntimeException("wrap-" + i, chainWithin16);
        }
        assertThat(FailureClassifier.classify(chainWithin16).category())
                .isEqualTo(FailureCategory.SCOPE_UNAVAILABLE);

        // 4. Depth > 16 stops at 16 without crossing limit
        Throwable beyond16 = new ScopeUnavailableException("too deep");
        for (int i = 0; i < 18; i++) {
            beyond16 = new RuntimeException("wrap-" + i, beyond16);
        }
        assertThat(FailureClassifier.classify(beyond16).category())
                .isEqualTo(FailureCategory.INTERNAL);
    }

    @Test
    void redactsSecretsFromUserMessageAndDegradedReason() {
        GuardrailTripException trip = new GuardrailTripException(
                "student_driving_graph",
                AgentGraphGuardrail.MAX_ROUNDS,
                "supervisor",
                "token sk-supersecret-1234567890 phone 13800138000 jdbc:mysql://10.0.0.1/db");
        ClassifiedFailure cf = FailureClassifier.classify(trip);
        assertThat(cf.degradedReason())
                .doesNotContain("sk-supersecret")
                .doesNotContain("13800138000")
                .doesNotContain("jdbc:mysql://");
        assertThat(cf.userMessage())
                .doesNotContain("sk-supersecret")
                .doesNotContain("13800138000")
                .doesNotContain("jdbc:mysql://");
    }

    @Test
    void preservesDegradedReasonCodeMapperAndAgentGraphRegistryCompatibility() {
        // DegradedReasonCodeMapper delegation
        assertThat(DegradedReasonCodeMapper.classifySpanError(null)).isEqualTo("UNKNOWN");
        assertThat(DegradedReasonCodeMapper.classifySpanError(
                new DeadlineExceededException("g", "a", Duration.ofMillis(10), Duration.ofSeconds(1))))
                .isEqualTo("TIMEOUT");
        assertThat(DegradedReasonCodeMapper.classifySpanError(
                new GuardrailTripException("g", AgentGraphGuardrail.MAX_LLM_CALLS, "a", "r")))
                .isEqualTo("GUARDRAIL");
        assertThat(DegradedReasonCodeMapper.classifySpanError(
                new AgentProviderFailureException("a", "boom")))
                .isEqualTo("PROVIDER_ERROR");
        assertThat(DegradedReasonCodeMapper.classifySpanError(new GraphRoutingException("bad")))
                .isEqualTo("ROUTING");
        assertThat(DegradedReasonCodeMapper.classifySpanError(new ScopeUnavailableException("no")))
                .isEqualTo("VALIDATION");
        assertThat(DegradedReasonCodeMapper.classifySpanError(new SecurityException("denied")))
                .isEqualTo("VALIDATION");
        assertThat(DegradedReasonCodeMapper.classifySpanError(new IllegalArgumentException("bad")))
                .isEqualTo("VALIDATION");
        assertThat(DegradedReasonCodeMapper.classifySpanError(new BusinessException(504, "t")))
                .isEqualTo("TIMEOUT");
        assertThat(DegradedReasonCodeMapper.classifySpanError(new BusinessException(502, "tool")))
                .isEqualTo("TOOL_ERROR");
        assertThat(DegradedReasonCodeMapper.classifySpanError(new BusinessException(400, "bad")))
                .isEqualTo("VALIDATION");
        assertThat(DegradedReasonCodeMapper.classifySpanError(new IllegalStateException("x")))
                .isEqualTo("UNKNOWN");

        // AgentGraphRegistry delegation
        assertThat(AgentGraphRegistry.classifyForResult(
                new AgentProviderFailureException("a", "未能获得一次可用模型调用额度")))
                .isEqualTo(AgentGraphGuardrail.MAX_DEADLINE);
        assertThat(AgentGraphRegistry.classifyForResult(
                new AgentProviderFailureException("a", "500 error")))
                .isEqualTo("provider");
        assertThat(AgentGraphRegistry.classifyForResult(new GraphRoutingException("bad")))
                .isEqualTo("routing");
        assertThat(AgentGraphRegistry.classifyForResult(new IllegalStateException("boom")))
                .isEqualTo("IllegalStateException");
        assertThat(AgentGraphRegistry.classifyForResult(new RuntimeException() {}))
                .isEqualTo("unknown");
    }

    private static RestClientResponseException httpStatus(int code) {
        HttpStatus status = HttpStatus.resolve(code);
        return new RestClientResponseException(
                "HTTP " + code,
                code,
                status == null ? "Err" : status.getReasonPhrase(),
                HttpHeaders.EMPTY,
                new byte[0],
                StandardCharsets.UTF_8);
    }
}
