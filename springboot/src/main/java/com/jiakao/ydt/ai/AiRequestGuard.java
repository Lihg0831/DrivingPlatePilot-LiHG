package com.jiakao.ydt.ai;

import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiMessage;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.RateLimitCounterStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Applies request-size and per-user rate limits before an AI request reaches
 * the model or any Agent Tool.
 */
@Component
public class AiRequestGuard {

    private final AiRateLimitProperties properties;
    private final RateLimitCounterStore counterStore;

    @Autowired
    public AiRequestGuard(
            AiRateLimitProperties properties,
            ObjectProvider<RateLimitCounterStore> counterStoreProvider) {
        this(
                properties,
                counterStoreProvider == null ? (RateLimitCounterStore) null : counterStoreProvider.getIfAvailable());
    }

    public AiRequestGuard(AiRateLimitProperties properties) {
        this(properties, new InMemoryRateLimitCounterStore());
    }

    AiRequestGuard(AiRateLimitProperties properties, Clock clock) {
        this(properties, clockedStore(Objects.requireNonNull(clock, "clock")));
    }

    public AiRequestGuard(AiRateLimitProperties properties, RateLimitCounterStore counterStore) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.counterStore = counterStore != null ? counterStore : new InMemoryRateLimitCounterStore();
    }

    public void checkChat(SecurityUser user, AiChatRequest request) {
        checkChat(user, request, null);
    }

    public void checkChat(SecurityUser user, AiChatRequest request, String clientKey) {
        rejectMalformedAuthenticatedUser(user);
        if (user != null && "UNKNOWN".equals(AiRolePolicy.resolve(user).roleCode())) {
            throw new BusinessException(403, "当前角色未授权使用 AI");
        }
        if (request != null) {
            checkLength(request.getMessage(), properties.getMaxMessageChars(), "消息长度");
            List<AiMessage> history = request.getHistory();
            if (history != null) {
                int maxHistoryMessages = properties.getMaxHistoryMessages();
                if (maxHistoryMessages > 0 && history.size() > maxHistoryMessages) {
                    throw new BusinessException("历史消息条数超过限制");
                }
                for (AiMessage item : history) {
                    if (item != null) {
                        checkLength(item.getContent(), properties.getMaxHistoryItemChars(), "历史消息长度");
                    }
                }
            }
        }
        String rateKey = user == null ? "guest:" + safeClientKey(clientKey) : "user:" + user.getId();
        checkRate("chat", rateKey, properties.getChatRequestsPerWindow());
    }

    public void checkAgent(SecurityUser user, DrivingAgentRequest request) {
        requireUser(user);
        if (request != null) {
            checkLength(request.goal(), properties.getMaxAgentGoalChars(), "目标长度");
            if (request.preferences() != null) {
                StudentPreferences.normalize(request.preferences());
            }
        }
        checkRate("agent", "user:" + user.getId(), properties.getAgentRequestsPerWindow());
    }

    public void checkRoleAgent(SecurityUser user, RoleAgentAnalysisRequest request) {
        requireUser(user);
        if (request == null) {
            throw new BusinessException("请求不能为空");
        }
        if (request.analysisType() == null || request.analysisType().isBlank()) {
            throw new BusinessException("analysisType 不能为空");
        }
        Integer periodDays = request.periodDays();
        // 2026-09-18：periodDays 在 HTTP 边界上是**可选**的（缺省 365 天）。解析器已经把"缺省/ null"
        // 解析成分析类型的目录缺省值，解析不到的未知分析类型也由 RoleAgentRuntime 的角色目录拒绝，
        // 因此这里只对越界值报错——null 是合法输入，执行服务还会再兜一次服务端缺省。
        if (periodDays != null && (periodDays < 1 || periodDays > 365)) {
            throw new BusinessException("periodDays 必须在 1 到 365 之间");
        }
        String focus = request.focus();
        RoleAgentSensitiveDataPolicy.rejectFocus(focus);
        if (focus != null && properties.getMaxRoleAgentFocusChars() > 0
                && focus.codePointCount(0, focus.length()) > properties.getMaxRoleAgentFocusChars()) {
            throw new BusinessException("关注点不能超过" + properties.getMaxRoleAgentFocusChars() + "个字符");
        }
        checkRate("role-agent", "user:" + user.getId(), properties.getRoleAgentRequestsPerWindow());
    }

    public void checkAdminModelTest(SecurityUser user) {
        requireUser(user);
        checkRate(
                "admin-model-test",
                "user:" + user.getId(),
                properties.getAdminModelTestRequestsPerWindow(),
                "模型连接测试过于频繁，请稍后重试");
    }

    public void checkSuggestions(SecurityUser user, String clientKey) {
        rejectMalformedAuthenticatedUser(user);
        if (user != null && (!user.isEnabled() || "UNKNOWN".equals(AiRolePolicy.resolve(user).roleCode()))) {
            throw new BusinessException(403, "当前角色未授权使用 AI");
        }
        String rateKey = user == null ? "guest:" + safeClientKey(clientKey) : "user:" + user.getId();
        checkRate(
                "suggestions",
                rateKey,
                properties.getSuggestionsRequestsPerWindow(),
                "推荐提示词请求过于频繁，请稍后重试");
    }

    public void checkExamTutor(SecurityUser user, String clientIp) {
        rejectMalformedAuthenticatedUser(user);
        if (user == null) {
            checkRate(
                    "exam-tutor-guest",
                    "guest:" + safeClientKey(clientIp),
                    properties.getGuestExamTutorRequestsPerWindow(),
                    "AI 讲题请求过于频繁，请稍后重试");
        } else {
            checkRate(
                    "exam-tutor",
                    "user:" + user.getId(),
                    properties.getExamTutorRequestsPerWindow(),
                    "AI 讲题请求过于频繁，请稍后重试");
        }
    }

    public void checkExamReview(SecurityUser user, String clientIp) {
        rejectMalformedAuthenticatedUser(user);
        String rateKey = user == null ? "guest:" + safeClientKey(clientIp) : "user:" + user.getId();
        checkRate(
                "exam-review",
                rateKey,
                properties.getExamReviewRequestsPerWindow(),
                "交卷复盘请求过于频繁，请稍后重试");
    }

    public void checkGuestSmartDrill(String clientIp) {
        checkRate(
                "guest-smart-drill",
                "guest:" + safeClientKey(clientIp),
                properties.getGuestSmartDrillRequestsPerWindow(),
                "游客变体巩固请求过于频繁，请稍后重试");
    }

    public void checkReviewInsightRefresh(SecurityUser user) {
        requireUser(user);
        checkRate(
                "review-insight-refresh",
                "user:" + user.getId(),
                properties.getReviewInsightRefreshRequestsPerWindow(),
                "口碑刷新请求过于频繁，请稍后重试");
    }

    public void checkVenueTips(SecurityUser user) {
        requireUser(user);
        checkRate(
                "venue-tips",
                "user:" + user.getId(),
                properties.getVenueTipsRequestsPerWindow(),
                "考场避坑清单请求过于频繁，请稍后重试");
    }

    public void checkCoachCopilot(SecurityUser user) {
        requireUser(user);
        checkRate(
                "coach-copilot",
                "user:" + user.getId(),
                properties.getCoachCopilotRequestsPerWindow(),
                "教练 AI 助手请求过于频繁，请稍后重试");
    }

    public void checkChatCopilot(SecurityUser user) {
        requireUser(user);
        checkRate(
                "chat-copilot",
                "user:" + user.getId(),
                properties.getChatCopilotRequestsPerWindow(),
                "对话 AI 助手请求过于频繁，请稍后重试");
    }

    public void checkFeedbackCopilot(SecurityUser user) {
        requireUser(user);
        checkRate(
                "feedback-copilot",
                "user:" + user.getId(),
                properties.getFeedbackCopilotRequestsPerWindow(),
                "反馈 AI 助手请求过于频繁，请稍后重试");
    }

    public void checkQuestionCopilot(SecurityUser user) {
        requireUser(user);
        checkRate(
                "question-copilot",
                "user:" + user.getId(),
                properties.getQuestionCopilotRequestsPerWindow(),
                "题库 AI 质检请求过于频繁，请稍后重试");
    }

    public void checkOpsBrief(SecurityUser user) {
        requireUser(user);
        checkRate(
                "ops-brief",
                "user:" + user.getId(),
                properties.getOpsBriefRequestsPerWindow(),
                "经营简报生成请求过于频繁，请稍后重试");
    }

    private void rejectMalformedAuthenticatedUser(SecurityUser user) {
        if (user != null && user.getId() == null) {
            throw new BusinessException(401, "登录状态无效");
        }
    }

    private void requireUser(SecurityUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "未登录");
        }
    }

    private void checkLength(String value, int maxLength, String label) {
        if (value != null && maxLength > 0 && value.length() > maxLength) {
            throw new BusinessException(label + "不能超过" + maxLength + "个字符");
        }
    }

    private String safeClientKey(String clientKey) {
        if (clientKey == null || clientKey.isBlank()) {
            return "unknown";
        }
        String normalized = clientKey.trim().replaceAll("[^A-Za-z0-9:._-]", "_");
        return normalized.length() <= 128 ? normalized : normalized.substring(0, 128);
    }

    private void checkRate(String operation, String rateKey, int maxRequests) {
        checkRate(operation, rateKey, maxRequests, "AI 请求过于频繁，请稍后重试");
    }

    private void checkRate(String operation, String rateKey, int maxRequests, String rejectedMessage) {
        if (!properties.isEnabled() || maxRequests <= 0) {
            return;
        }
        int windowSeconds = Math.max(1, properties.getWindowSeconds());
        String compositeKey = "rl:ai:" + operation + ":" + rateKey;
        if (!counterStore.tryAcquire(compositeKey, maxRequests, Duration.ofSeconds(windowSeconds))) {
            throw new BusinessException(429, rejectedMessage);
        }
    }

    private static RateLimitCounterStore clockedStore(Clock clock) {
        ConcurrentMap<String, long[]> buckets = new ConcurrentHashMap<>();
        return (key, maxRequests, window) -> {
            if (key == null || key.isBlank() || maxRequests <= 0) {
                return true;
            }
            long windowMs = Math.max(1_000L, window == null ? 1_000L : window.toMillis());
            long nowMs = Instant.now(clock).toEpochMilli();
            boolean[] allowed = {false};
            buckets.compute(key, (ignored, current) -> {
                long[] b = current;
                if (b == null || nowMs - b[0] >= windowMs) {
                    b = new long[]{nowMs, 0L};
                }
                if (b[1] >= maxRequests) {
                    allowed[0] = false;
                    return b;
                }
                allowed[0] = true;
                return new long[]{b[0], b[1] + 1L};
            });
            return allowed[0];
        };
    }
}
