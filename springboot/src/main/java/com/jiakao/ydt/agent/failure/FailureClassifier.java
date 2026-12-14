package com.jiakao.ydt.agent.failure;

import com.jiakao.ydt.agent.graph.runtime.AgentGraphGuardrail;
import com.jiakao.ydt.agent.graph.runtime.AgentProviderFailureException;
import com.jiakao.ydt.agent.graph.runtime.DeadlineExceededException;
import com.jiakao.ydt.agent.graph.runtime.GraphRoutingException;
import com.jiakao.ydt.agent.graph.runtime.GuardrailTripException;
import com.jiakao.ydt.agent.observability.DegradedReasonCodeMapper;
import com.jiakao.ydt.agent.role.scope.ScopeUnavailableException;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.dao.DataAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 统一异常 / 原因码分类器（SPEC-06 §8, FR-06-04, AC-06-03）。
 *
 * <p>作为全链路唯一的失败分类核心：</p>
 * <ul>
 *   <li>遍历 cause 链上限 {@value #MAX_CAUSE_DEPTH} 层，使用对象身份集合防环；</li>
 *   <li>绝不将 {@link SecurityException}、{@link ScopeUnavailableException}、
 *       {@code BusinessException(401/403)} 或模型鉴权错误（401/403）映射为 {@code NO_DATA}；</li>
 *   <li>统一服务于 {@code AgentGraphRegistry}、{@code DegradedReasonCodeMapper}
 *       以及 {@code AgentAnalysisOutcome}。</li>
 * </ul>
 */
public final class FailureClassifier {

    public static final int MAX_CAUSE_DEPTH = 16;

    private static final String DEADLINE_REASON = "运行预算不足，无法再发起一次模型调用";
    private static final String UNKNOWN_ABORT_REASON = "图运行提前中止（未识别的失败类型）";
    private static final Pattern HTTP_STATUS_IN_TEXT = Pattern.compile("\\b(401|403|408|429|502|503|504)\\b");

    private FailureClassifier() {
    }

    /**
     * 对异常及其原因链执行统一分类。
     */
    public static ClassifiedFailure classify(Throwable failure) {
        if (failure == null) {
            return new ClassifiedFailure(
                    FailureCategory.INTERNAL,
                    "unknown",
                    UNKNOWN_ABORT_REASON,
                    "UNKNOWN",
                    "AgentFailure",
                    "Agent 执行失败",
                    true,
                    false);
        }

        ChainWalk walk = walkChain(failure);
        String spanErrorCategory = computeSpanErrorCategory(walk.chain());

        GuardrailTripException guardrail = firstInChain(walk.chain(), GuardrailTripException.class);
        if (guardrail != null) {
            String safeReason = redact(guardrail.reason());
            String degradedReason = "护栏 " + AgentGraphGuardrail.displayName(guardrail.guardrail())
                    + " 触发（节点 " + guardrail.agent() + "）：" + safeReason;
            return new ClassifiedFailure(
                    FailureCategory.GUARDRAIL_TRIPPED,
                    guardrail.guardrail(),
                    degradedReason,
                    spanErrorCategory,
                    "AgentFailure",
                    "护栏触发，本次运行已切换降级输出",
                    false,
                    false);
        }

        DeadlineExceededException deadline = firstInChain(walk.chain(), DeadlineExceededException.class);
        if (deadline != null) {
            return new ClassifiedFailure(
                    FailureCategory.DEADLINE_EXCEEDED,
                    AgentGraphGuardrail.MAX_DEADLINE,
                    DEADLINE_REASON,
                    spanErrorCategory,
                    "TIMEOUT",
                    "Agent 执行超时",
                    true,
                    false);
        }

        AgentProviderFailureException providerFailure = firstInChain(walk.chain(), AgentProviderFailureException.class);
        if (providerFailure != null) {
            if (isSwallowedDeadline(providerFailure)) {
                return new ClassifiedFailure(
                        FailureCategory.DEADLINE_EXCEEDED,
                        AgentGraphGuardrail.MAX_DEADLINE,
                        DEADLINE_REASON,
                        spanErrorCategory,
                        "TIMEOUT",
                        "Agent 执行超时",
                        true,
                        false);
            }
            ClassifiedFailure sub = classifyProviderExcerpt(
                    providerFailure.providerExcerpt(),
                    "provider",
                    "模型服务调用失败（节点 " + providerFailure.agent() + "）",
                    spanErrorCategory);
            return sub;
        }

        GraphRoutingException routingFailure = firstInChain(walk.chain(), GraphRoutingException.class);
        if (routingFailure != null) {
            return new ClassifiedFailure(
                    FailureCategory.INTERNAL,
                    "routing",
                    "调度未能在候选节点里给出合法目标",
                    spanErrorCategory,
                    "AgentFailure",
                    "调度未收敛，已切换降级输出",
                    false,
                    false);
        }

        String graphKind = walk.innermostSimpleName().isEmpty() ? "unknown" : walk.innermostSimpleName();
        return classifyNonGraphSpecialFailure(walk.chain(), graphKind, spanErrorCategory);
    }

    /**
     * 按规范降级/失败原因码构造 {@link ClassifiedFailure}（供结果装配与历史还原使用）。
     */
    public static ClassifiedFailure classifyReasonCode(String rawReasonCode) {
        String code = DegradedReasonCodeMapper.normalizeCode(rawReasonCode);
        if (code == null || code.isBlank()) {
            return new ClassifiedFailure(
                    FailureCategory.INTERNAL, "unknown", "", "UNKNOWN", "AgentFailure",
                    "Agent 执行失败", true, false);
        }
        return switch (code) {
            case "DELIVERY_FACT_CONSTRAINT", "FORMATTER_FAILURE" -> new ClassifiedFailure(
                    FailureCategory.VERIFICATION_FAILED, code,
                    DegradedReasonCodeMapper.labelOf(code), "VALIDATION", "AgentFailure",
                    "输出未通过事实约束校验，已切换安全降级结果", false, false);
            case "MAX_ROUNDS", "MAX_LLM_CALLS", "MAX_TOTAL_TOKENS", "EXPERT_ROUND_LIMIT" -> new ClassifiedFailure(
                    FailureCategory.GUARDRAIL_TRIPPED, code,
                    DegradedReasonCodeMapper.labelOf(code), "GUARDRAIL", "AgentFailure",
                    "护栏触发，本次运行已切换降级输出", false, false);
            case "MAX_DEADLINE", "TIMEOUT" -> new ClassifiedFailure(
                    FailureCategory.DEADLINE_EXCEEDED, code,
                    DegradedReasonCodeMapper.labelOf(code), "TIMEOUT", "TIMEOUT",
                    "Agent 执行超时", true, false);
            case "SCOPE_UNAVAILABLE" -> new ClassifiedFailure(
                    FailureCategory.SCOPE_UNAVAILABLE, code,
                    DegradedReasonCodeMapper.labelOf(code), "VALIDATION", "SCOPE_UNAVAILABLE",
                    "当前身份范围不可用", false, true);
            case "TOOL_ERROR", "TOOL_FAILURE" -> new ClassifiedFailure(
                    FailureCategory.TOOL_REJECTED, code,
                    DegradedReasonCodeMapper.labelOf(code), "TOOL_ERROR", "TOOL_FAILURE",
                    "Agent 数据读取失败", false, false);
            case "INVALID_REQUEST" -> new ClassifiedFailure(
                    FailureCategory.INPUT_INVALID, code,
                    DegradedReasonCodeMapper.labelOf(code), "VALIDATION", "INVALID_REQUEST",
                    "Agent 请求不受支持", false, true);
            case "PROVIDER_ERROR" -> new ClassifiedFailure(
                    FailureCategory.INTERNAL, "provider",
                    DegradedReasonCodeMapper.labelOf(code), "PROVIDER_ERROR", "AgentFailure",
                    "模型服务异常", true, false);
            case "ROUTING_ERROR" -> new ClassifiedFailure(
                    FailureCategory.INTERNAL, "routing",
                    DegradedReasonCodeMapper.labelOf(code), "ROUTING", "AgentFailure",
                    "调度未收敛", false, false);
            default -> new ClassifiedFailure(
                    FailureCategory.INTERNAL, code,
                    DegradedReasonCodeMapper.labelOf(code), "UNKNOWN", "AgentFailure",
                    "Agent 执行失败", true, false);
        };
    }

    /**
     * 在原因链（最多 {@value #MAX_CAUSE_DEPTH} 层，环路安全）中查找首个指定类型异常。
     */
    public static <T extends Throwable> T findInChain(Throwable failure, Class<T> type) {
        if (failure == null || type == null) {
            return null;
        }
        return firstInChain(walkChain(failure).chain(), type);
    }

    private static ClassifiedFailure classifyNonGraphSpecialFailure(
            List<Throwable> chain,
            String graphKind,
            String spanErrorCategory) {
        ScopeUnavailableException scopeEx = firstInChain(chain, ScopeUnavailableException.class);
        if (scopeEx != null) {
            return new ClassifiedFailure(
                    FailureCategory.SCOPE_UNAVAILABLE,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "SCOPE_UNAVAILABLE",
                    "当前身份范围不可用",
                    false,
                    true);
        }

        SecurityException securityEx = firstInChain(chain, SecurityException.class);
        if (securityEx != null) {
            return new ClassifiedFailure(
                    FailureCategory.TOOL_REJECTED,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "TOOL_FAILURE",
                    "工具调用权限校验未通过",
                    false,
                    false);
        }

        RestClientResponseException restEx = firstInChain(chain, RestClientResponseException.class);
        if (restEx != null) {
            return classifyHttpStatus(restEx.getStatusCode().value(), graphKind, UNKNOWN_ABORT_REASON,
                    spanErrorCategory, true);
        }

        NonTransientAiException nonTransient = firstInChain(chain, NonTransientAiException.class);
        if (nonTransient != null) {
            return classifySpringAiException(nonTransient.getMessage(), false, graphKind, spanErrorCategory);
        }

        TransientAiException transientEx = firstInChain(chain, TransientAiException.class);
        if (transientEx != null) {
            return classifySpringAiException(transientEx.getMessage(), true, graphKind, spanErrorCategory);
        }

        // 持久化异常优先于 TimeoutException，防止 QueryTimeoutException 等被误归为模型超时
        DataAccessException dataEx = firstInChain(chain, DataAccessException.class);
        SQLException sqlEx = firstInChain(chain, SQLException.class);
        if (dataEx != null || sqlEx != null) {
            return new ClassifiedFailure(
                    FailureCategory.PERSISTENCE_FAILED,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "AgentFailure",
                    "运行记录持久化失败",
                    true,
                    false);
        }

        if (isTransportTimeoutInChain(chain)) {
            return new ClassifiedFailure(
                    FailureCategory.PROVIDER_TIMEOUT,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "TIMEOUT",
                    "模型服务连接超时",
                    true,
                    false);
        }

        BusinessException biz = firstInChain(chain, BusinessException.class);
        if (biz != null) {
            return classifyBusinessException(biz, graphKind, spanErrorCategory);
        }

        IllegalArgumentException iae = firstInChain(chain, IllegalArgumentException.class);
        if (iae != null) {
            return new ClassifiedFailure(
                    FailureCategory.INPUT_INVALID,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "INVALID_REQUEST",
                    "Agent 请求参数无效",
                    false,
                    true);
        }

        return new ClassifiedFailure(
                FailureCategory.INTERNAL,
                graphKind,
                UNKNOWN_ABORT_REASON,
                spanErrorCategory,
                "AgentFailure",
                "Agent 执行失败",
                true,
                false);
    }

    private static ClassifiedFailure classifyBusinessException(
            BusinessException biz,
            String graphKind,
            String spanErrorCategory) {
        int code = biz.getCode();
        if (code == 401 || code == 403) {
            return new ClassifiedFailure(
                    FailureCategory.SCOPE_UNAVAILABLE,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "SCOPE_UNAVAILABLE",
                    "当前身份范围不可用",
                    false,
                    true);
        }
        if (code == 504) {
            return new ClassifiedFailure(
                    FailureCategory.DEADLINE_EXCEEDED,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "TIMEOUT",
                    "Agent 执行超时",
                    true,
                    false);
        }
        if (code == 502) {
            return new ClassifiedFailure(
                    FailureCategory.TOOL_REJECTED,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "TOOL_FAILURE",
                    "Agent 数据读取失败",
                    false,
                    false);
        }
        if (code == 429) {
            return new ClassifiedFailure(
                    FailureCategory.PROVIDER_RATE_LIMIT,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "INVALID_REQUEST",
                    "请求过于频繁，请稍后重试",
                    true,
                    true);
        }
        return new ClassifiedFailure(
                FailureCategory.INPUT_INVALID,
                graphKind,
                UNKNOWN_ABORT_REASON,
                spanErrorCategory,
                "INVALID_REQUEST",
                "Agent 请求不受支持",
                false,
                true);
    }

    private static ClassifiedFailure classifySpringAiException(
            String rawMessage,
            boolean defaultRetryable,
            String graphKind,
            String spanErrorCategory) {
        Integer status = extractHttpStatus(rawMessage);
        if (status != null) {
            return classifyHttpStatus(status, graphKind, UNKNOWN_ABORT_REASON, spanErrorCategory, defaultRetryable);
        }
        if (isTimeoutText(rawMessage)) {
            return new ClassifiedFailure(
                    FailureCategory.PROVIDER_TIMEOUT,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "TIMEOUT",
                    "模型服务调用超时",
                    true,
                    false);
        }
        if (isAuthText(rawMessage)) {
            return new ClassifiedFailure(
                    FailureCategory.PROVIDER_AUTH,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "AgentFailure",
                    "模型服务鉴权失败，请检查模型配置",
                    false,
                    false);
        }
        if (isRateLimitText(rawMessage)) {
            return new ClassifiedFailure(
                    FailureCategory.PROVIDER_RATE_LIMIT,
                    graphKind,
                    UNKNOWN_ABORT_REASON,
                    spanErrorCategory,
                    "AgentFailure",
                    "模型服务触发限流，请稍后重试",
                    true,
                    false);
        }
        return new ClassifiedFailure(
                FailureCategory.INTERNAL,
                graphKind,
                UNKNOWN_ABORT_REASON,
                spanErrorCategory,
                "AgentFailure",
                "模型服务响应异常",
                defaultRetryable,
                false);
    }

    private static ClassifiedFailure classifyProviderExcerpt(
            String excerpt,
            String graphKind,
            String degradedReason,
            String spanErrorCategory) {
        Integer status = extractHttpStatus(excerpt);
        if (status != null) {
            return classifyHttpStatus(status, graphKind, degradedReason, spanErrorCategory, true);
        }
        if (isAuthText(excerpt)) {
            return new ClassifiedFailure(
                    FailureCategory.PROVIDER_AUTH,
                    graphKind,
                    degradedReason,
                    spanErrorCategory,
                    "AgentFailure",
                    "模型服务鉴权失败，请检查模型配置",
                    false,
                    false);
        }
        if (isRateLimitText(excerpt)) {
            return new ClassifiedFailure(
                    FailureCategory.PROVIDER_RATE_LIMIT,
                    graphKind,
                    degradedReason,
                    spanErrorCategory,
                    "AgentFailure",
                    "模型服务触发限流，请稍后重试",
                    true,
                    false);
        }
        if (isTimeoutText(excerpt)) {
            return new ClassifiedFailure(
                    FailureCategory.PROVIDER_TIMEOUT,
                    graphKind,
                    degradedReason,
                    spanErrorCategory,
                    "TIMEOUT",
                    "模型服务调用超时",
                    true,
                    false);
        }
        return new ClassifiedFailure(
                FailureCategory.INTERNAL,
                graphKind,
                degradedReason,
                spanErrorCategory,
                "AgentFailure",
                "模型服务调用失败，已切换降级汇总输出",
                true,
                false);
    }

    private static ClassifiedFailure classifyHttpStatus(
            int status,
            String graphKind,
            String degradedReason,
            String spanErrorCategory,
            boolean defaultRetryable) {
        if (status == 401 || status == 403) {
            return new ClassifiedFailure(
                    FailureCategory.PROVIDER_AUTH,
                    graphKind,
                    degradedReason,
                    spanErrorCategory,
                    "AgentFailure",
                    "模型服务鉴权失败，请检查模型配置",
                    false,
                    false);
        }
        if (status == 429) {
            return new ClassifiedFailure(
                    FailureCategory.PROVIDER_RATE_LIMIT,
                    graphKind,
                    degradedReason,
                    spanErrorCategory,
                    "AgentFailure",
                    "模型服务触发限流，请稍后重试",
                    true,
                    false);
        }
        if (status == 408 || status == 504) {
            return new ClassifiedFailure(
                    FailureCategory.PROVIDER_TIMEOUT,
                    graphKind,
                    degradedReason,
                    spanErrorCategory,
                    "TIMEOUT",
                    "模型服务调用超时",
                    true,
                    false);
        }
        return new ClassifiedFailure(
                FailureCategory.INTERNAL,
                graphKind,
                degradedReason,
                spanErrorCategory,
                "AgentFailure",
                "模型服务响应异常",
                defaultRetryable,
                false);
    }

    private static String computeSpanErrorCategory(List<Throwable> chain) {
        for (Throwable current : chain) {
            if (current instanceof DeadlineExceededException) {
                return "TIMEOUT";
            }
            if (current instanceof GuardrailTripException) {
                return "GUARDRAIL";
            }
            if (current instanceof AgentProviderFailureException) {
                return "PROVIDER_ERROR";
            }
            if (current instanceof GraphRoutingException) {
                return "ROUTING";
            }
            if (current instanceof ScopeUnavailableException) {
                return "VALIDATION";
            }
            if (current instanceof SecurityException || current instanceof IllegalArgumentException) {
                return "VALIDATION";
            }
            if (current instanceof BusinessException biz) {
                if (biz.getCode() == 504) {
                    return "TIMEOUT";
                }
                if (biz.getCode() == 502) {
                    return "TOOL_ERROR";
                }
                return "VALIDATION";
            }
            if (current instanceof RestClientResponseException restEx) {
                int code = restEx.getStatusCode().value();
                return (code == 408 || code == 504) ? "TIMEOUT" : "PROVIDER_ERROR";
            }
            if (current instanceof NonTransientAiException || current instanceof TransientAiException) {
                return isTimeoutText(current.getMessage()) ? "TIMEOUT" : "PROVIDER_ERROR";
            }
            if (current instanceof SocketTimeoutException
                    || current instanceof HttpTimeoutException
                    || current instanceof TimeoutException
                    || current instanceof InterruptedIOException) {
                return "TIMEOUT";
            }
        }
        return "UNKNOWN";
    }

    private static boolean isSwallowedDeadline(AgentProviderFailureException failure) {
        String excerpt = failure.providerExcerpt();
        return excerpt != null && excerpt.contains("未能获得一次可用模型调用额度");
    }

    private static boolean isTransportTimeoutInChain(List<Throwable> chain) {
        for (Throwable ex : chain) {
            if (ex instanceof SocketTimeoutException
                    || ex instanceof HttpTimeoutException
                    || ex instanceof TimeoutException
                    || ex instanceof InterruptedIOException) {
                return true;
            }
        }
        return false;
    }

    private static Integer extractHttpStatus(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher matcher = HTTP_STATUS_IN_TEXT.matcher(text);
        if (matcher.find()) {
            try {
                return Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static boolean isAuthText(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("unauthorized")
                || lower.contains("forbidden")
                || lower.contains("invalidapikey")
                || lower.contains("invalid_api_key")
                || lower.contains("authentication");
    }

    private static boolean isRateLimitText(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("too many requests")
                || lower.contains("ratelimit")
                || lower.contains("rate_limit")
                || lower.contains("throttl");
    }

    private static boolean isTimeoutText(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("timeout")
                || lower.contains("timed out")
                || lower.contains("sockettimeout")
                || lower.contains("httptimeout");
    }

    private static String redact(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        return RoleAgentSensitiveDataPolicy.redactModelText(text)
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static <T extends Throwable> T firstInChain(List<Throwable> chain, Class<T> type) {
        for (Throwable current : chain) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
        }
        return null;
    }

    private static ChainWalk walkChain(Throwable failure) {
        List<Throwable> chain = new ArrayList<>(8);
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = failure;
        Throwable lastVisited = failure;
        boolean exceededLimit = false;
        for (int depth = 0; current != null; depth++) {
            if (depth >= MAX_CAUSE_DEPTH) {
                exceededLimit = true;
                break;
            }
            if (!visited.add(current)) {
                break;
            }
            chain.add(current);
            lastVisited = current;
            Throwable cause = current.getCause();
            if (cause == null || cause == current) {
                break;
            }
            current = cause;
        }
        String innermostSimpleName = exceededLimit
                ? failure.getClass().getSimpleName()
                : lastVisited.getClass().getSimpleName();
        return new ChainWalk(List.copyOf(chain), innermostSimpleName == null ? "" : innermostSimpleName);
    }

    private record ChainWalk(List<Throwable> chain, String innermostSimpleName) {
    }
}
