package com.jiakao.ydt.opsbrief.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.l2.grounded.FactCatalog;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.narrative.NarrativeVerifier;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.examai.service.StreamingThinkTagFilter;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.opsbrief.config.OpsBriefProperties;
import com.jiakao.ydt.opsbrief.dto.OpsBriefRequest;
import com.jiakao.ydt.opsbrief.dto.OpsBriefVO;
import com.jiakao.ydt.opsbrief.dto.OpsBriefVO.BriefActionVO;
import com.jiakao.ydt.opsbrief.dto.OpsBriefVO.BriefFactItem;
import com.jiakao.ydt.opsbrief.dto.OpsBriefVO.BriefPointVO;
import com.jiakao.ydt.opsbrief.service.OpsBriefFactCollector.CollectedLedger;
import com.jiakao.ydt.opsbrief.service.OpsBriefFactCollector.MetricSignal;
import com.jiakao.ydt.security.SecurityUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Fact-ID 锚定周/月经营简报核心服务（#10B）。
 *
 * <p>服务端强定 {@code SCHOOL}/{@code ADMIN} 范围；全部 KPI 数值由 {@link OpsBriefFactCollector}
 * 确定性产出；LLM 仅做轻量结构化洞察，并经 Fact-ID 白名单 + {@link NarrativeVerifier#factGroundedSafetyViolation}
 * 硬红线安全门禁清洗后与权威指标表拼装成最终 Markdown；内置 5 分钟指纹 LRU 缓存与 30 秒原子冷却。</p>
 */
@Service
public class OpsBriefService {

    private static final Logger log = LoggerFactory.getLogger(OpsBriefService.class);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int MAX_FOCUS_CODE_POINTS = 120;
    private static final int COOLDOWN_CLEANUP_THRESHOLD = 2_000;
    private static final Set<String> VALID_PRIORITIES = Set.of("P0", "P1", "P2");
    private static final Set<String> SAFE_GENERAL_NUMBERS = Set.of("0", "100");
    private static final Set<String> SAFE_ACTION_SLA_NUMBERS = Set.of("24", "48", "72");
    private static final Pattern RAW_TABLE_NAME = Pattern.compile(
            "(?<![A-Za-z0-9_])(?:biz|sys)_[a-z0-9_]+(?![A-Za-z0-9_])", Pattern.CASE_INSENSITIVE);

    private final OpsBriefFactCollector factCollector;
    private final SysSchoolMapper schoolMapper;
    private final OpsBriefProperties properties;
    @Nullable
    private final AgentModelResolver agentModelResolver;
    @Nullable
    private final AgentModelClientCache clientCache;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final Map<String, CachedBrief> lruCache;
    private final ConcurrentHashMap<String, Instant> refreshCooldowns = new ConcurrentHashMap<>();
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;

    @Autowired
    public OpsBriefService(
            OpsBriefFactCollector factCollector,
            SysSchoolMapper schoolMapper,
            OpsBriefProperties properties,
            ObjectProvider<AgentModelResolver> agentModelResolverProvider,
            ObjectProvider<AgentModelClientCache> clientCacheProvider,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            ObjectMapper objectMapper) {
        this(
                factCollector,
                schoolMapper,
                properties,
                agentModelResolverProvider == null ? null : agentModelResolverProvider.getIfAvailable(),
                clientCacheProvider == null ? null : clientCacheProvider.getIfAvailable(),
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                objectMapper,
                Clock.system(SHANGHAI_ZONE));
    }

    public OpsBriefService(
            OpsBriefFactCollector factCollector,
            SysSchoolMapper schoolMapper,
            OpsBriefProperties properties,
            @Nullable AgentModelResolver agentModelResolver,
            @Nullable AgentModelClientCache clientCache,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            ObjectMapper objectMapper,
            @Nullable Clock clock) {
        this.factCollector = Objects.requireNonNull(factCollector, "factCollector");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.agentModelResolver = agentModelResolver;
        this.clientCache = clientCache;
        this.homeChatModelResolver = homeChatModelResolver;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
        int maxEntries = properties.boundedMaxCacheEntries();
        this.lruCache = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CachedBrief> eldest) {
                return size() > maxEntries;
            }
        };
    }

    public OpsBriefVO generateBrief(SecurityUser user, @Nullable OpsBriefRequest request) {
        ResolvedScope scope = resolveScope(user);
        String periodType = request == null ? OpsBriefRequest.PERIOD_WEEKLY : request.normalizedPeriodType();
        String rawFocus = request == null ? null : request.focus();
        String safeFocus = validateAndSanitizeFocus(rawFocus);
        String focusHash = sha256Short(safeFocus);
        boolean forceRefresh = request != null && request.isForceRefresh();

        LocalDateTime now = nowLocal();
        CollectedLedger ledger = factCollector.collect(
                scope.scopeType(), scope.schoolId(), scope.scopeName(), periodType, now);

        String cacheKey = scope.scopeType() + ":" + (scope.schoolId() == null ? "0" : scope.schoolId())
                + ":" + periodType + ":" + focusHash;

        if (!properties.isEnabled()) {
            return buildDeterministicBrief(ledger, safeFocus, now);
        }

        if (!forceRefresh) {
            Optional<OpsBriefVO> hit = getFromCache(cacheKey, ledger.factFingerprint());
            if (hit.isPresent()) {
                return hit.get().withCacheMetadata(true, 0);
            }
        } else {
            int remaining = tryAcquireRefreshCooldown(user.getId() + ":" + periodType);
            if (remaining > 0) {
                Optional<OpsBriefVO> hit = getFromCache(cacheKey, ledger.factFingerprint());
                if (hit.isPresent()) {
                    return hit.get().withCacheMetadata(true, remaining);
                }
                return buildDeterministicBrief(ledger, safeFocus, now).withCacheMetadata(false, remaining);
            }
        }

        OpsBriefVO deterministic = buildDeterministicBrief(ledger, safeFocus, now);
        OpsBriefVO result = deterministic;

        if (properties.isLlmEnabled()) {
            boolean budgetBlocked = finopsBudgetGuard != null
                    && finopsBudgetGuard.checkAndRecordBlocked(
                            FinopsFeatureCode.OPS_BRIEF,
                            scope.roleCode(),
                            user.getId(),
                            scope.schoolId(),
                            null,
                            "OPENAI_COMPATIBLE",
                            "default",
                            FinopsTierLevel.FLAGSHIP.name()).blocked();
            ResolvedClient client = budgetBlocked ? null : resolveModelClient(scope.roleCode());
            if (client != null) {
                try {
                    List<Message> messages = buildLlmMessages(ledger, safeFocus);
                    String raw = callModelWithFallbackOptions(scope.roleCode(), user.getId(), scope.schoolId(), client, messages);
                    Optional<OpsBriefVO> llmBrief = parseAndVerifyLlmBrief(raw, ledger, deterministic, safeFocus, now);
                    if (llmBrief.isPresent()) {
                        result = llmBrief.get();
                    }
                } catch (RuntimeException ex) {
                    log.warn("ops_brief_llm_failed scopeType={} periodType={} errorType={}",
                            scope.scopeType(), periodType, ex.getClass().getSimpleName());
                }
            }
        }

        putInCache(cacheKey, ledger.factFingerprint(), result);
        return result;
    }

    private ResolvedScope resolveScope(@Nullable SecurityUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "未登录");
        }
        String role = user.getRoleCode() == null ? "" : user.getRoleCode().trim().toUpperCase(Locale.ROOT);
        if (Roles.ADMIN.equals(role)) {
            return new ResolvedScope(Roles.ADMIN, OpsBriefVO.SCOPE_ADMIN, null, "全平台");
        }
        if (Roles.SCHOOL.equals(role)) {
            Long schoolId = user.getSchoolId();
            if (schoolId == null || schoolId <= 0) {
                throw new BusinessException(403, "当前驾校账号未绑定驾校，无法生成本校经营简报");
            }
            SysSchool school = schoolMapper.selectById(schoolId);
            String scopeName = "本校驾校";
            if (school != null) {
                if (school.getShortName() != null && !school.getShortName().isBlank()) {
                    scopeName = school.getShortName().trim();
                } else if (school.getName() != null && !school.getName().isBlank()) {
                    scopeName = school.getName().trim();
                }
            }
            return new ResolvedScope(Roles.SCHOOL, OpsBriefVO.SCOPE_SCHOOL, schoolId, scopeName);
        }
        throw new BusinessException(403, "仅驾校与平台管理员可生成经营简报");
    }

    private String validateAndSanitizeFocus(@Nullable String rawFocus) {
        if (rawFocus == null || rawFocus.isBlank()) {
            return "";
        }
        String trimmed = rawFocus.trim();
        if (trimmed.codePointCount(0, trimmed.length()) > MAX_FOCUS_CODE_POINTS) {
            throw new BusinessException(400, "关注点不能超过 " + MAX_FOCUS_CODE_POINTS + " 个字符");
        }
        return sanitizeText(trimmed, MAX_FOCUS_CODE_POINTS);
    }

    private OpsBriefVO buildDeterministicBrief(CollectedLedger ledger, String safeFocus, LocalDateTime now) {
        List<BriefPointVO> highlights = new ArrayList<>();
        List<BriefPointVO> risks = new ArrayList<>();
        List<BriefActionVO> actions = new ArrayList<>();

        Map<String, BriefFactItem> factMap = new LinkedHashMap<>();
        for (BriefFactItem f : ledger.facts()) {
            factMap.put(f.factId(), f);
        }

        // Highlights: positive growth or stable high performance
        for (MetricSignal sig : ledger.signals()) {
            BriefFactItem item = factMap.get(sig.factId());
            if (item == null) continue;
            if (BriefFactItem.TREND_UP.equals(item.trend()) && !"F8".equals(sig.factId())) {
                highlights.add(new BriefPointVO(
                        sig.label() + "环比增长",
                        sig.label() + "本周期达 " + item.currentValue() + "，环比 " + item.deltaText() + "，" + item.detail() + "。",
                        List.of(sig.factId())));
            }
            if (highlights.size() >= 3) break;
        }
        if (highlights.isEmpty()) {
            BriefFactItem f1 = factMap.get("F1");
            BriefFactItem f2 = factMap.get("F2");
            highlights.add(new BriefPointVO(
                    "核心教学与招生节奏保持运行",
                    "本周期新增报名 " + (f1 == null ? "0 人" : f1.currentValue())
                            + "，练车预约 " + (f2 == null ? "0 次" : f2.currentValue()) + "，各项业务数据平稳归档。",
                    List.of("F1", "F2")));
        }

        // Risks: alert counts or downward trend
        for (MetricSignal sig : ledger.signals()) {
            BriefFactItem item = factMap.get(sig.factId());
            if (item == null) continue;
            if ("F8".equals(sig.factId()) && sig.alertCount() > 0) {
                risks.add(new BriefPointVO(
                        "高危平台反馈待闭环",
                        item.detail() + "，需优先分诊并安排官方回复。",
                        List.of("F8")));
            } else if ("F9".equals(sig.factId()) && sig.alertCount() > 0) {
                risks.add(new BriefPointVO(
                        "题库存在缺失或过短解析",
                        item.detail() + "，建议通过题库一键体检批量补全待审解析。",
                        List.of("F9")));
            } else if ("F6".equals(sig.factId()) && sig.alertCount() > 0) {
                risks.add(new BriefPointVO(
                        "出现低星评价预警",
                        item.detail() + "，建议结合口碑短板标签定向回访。",
                        List.of("F6")));
            } else if ("F1".equals(sig.factId()) && sig.alertCount() > 0) {
                risks.add(new BriefPointVO(
                        "待审报名线索积压",
                        item.detail() + "，请及时跟进避免生源流失。",
                        List.of("F1")));
            } else if (BriefFactItem.TREND_DOWN.equals(item.trend()) && !"F8".equals(sig.factId())) {
                risks.add(new BriefPointVO(
                        sig.label() + "环比回落",
                        sig.label() + "本周期为 " + item.currentValue() + "，环比 " + item.deltaText()
                                + "，" + trendDownAdviceFor(sig.factId()),
                        List.of(sig.factId())));
            }
            if (risks.size() >= 3) break;
        }
        if (risks.isEmpty()) {
            risks.add(new BriefPointVO(
                    "暂未触发显著经营异常",
                    "本周期核心指标未见明显下滑或高危积压，建议持续关注评价口碑与约车履约体验。",
                    List.of("F2", "F6")));
        }

        // Actions
        boolean isAdmin = OpsBriefVO.SCOPE_ADMIN.equals(ledger.scopeType());
        if (isAdmin) {
            actions.add(new BriefActionVO("P0", "优先清零高危未解决平台反馈，对共性工单统一发布官方说明", "平台运营管理员", List.of("F8")));
            actions.add(new BriefActionVO("P1", "运行题库 AI 一键体检并分批审核补全缺失解析，同步更新知识库", "题库教研管理员", List.of("F9")));
            actions.add(new BriefActionVO("P2", "复盘低星评价关联驾校与约考通过率波动，输出下周期重点帮扶清单", "平台治理团队", List.of("F4", "F6")));
        } else {
            actions.add(new BriefActionVO("P0", "48 小时内完成待审核报名跟进与分班，提升新线索转化率", "驾校招生负责", List.of("F1")));
            actions.add(new BriefActionVO("P1", "排查取消预约与练车排期冲突，提升教练签到与课时履约率", "驾校教务排班", List.of("F2", "F3")));
            actions.add(new BriefActionVO("P2", "针对低星评价及口碑待改善标签开展学员回访与教练带教复盘", "驾校服务负责人", List.of("F6")));
        }

        String headline = ledger.scopeName() + ledger.periodLabel() + "（" + ledger.startDate() + " 至 " + ledger.endDate() + "）"
                + (safeFocus.isEmpty() ? "" : " · 聚焦：" + safeFocus);

        String markdown = assembleAuthoritativeMarkdown(ledger, headline, highlights, risks, actions, safeFocus);
        return new OpsBriefVO(
                ledger.scopeType(),
                ledger.scopeName(),
                ledger.periodType(),
                ledger.periodDays(),
                ledger.periodLabel(),
                ledger.startDate(),
                ledger.endDate(),
                headline,
                ledger.facts(),
                highlights,
                risks,
                actions,
                ledger.reviewTags(),
                markdown,
                OpsBriefVO.SOURCE_RULE,
                false,
                0,
                now);
    }

    private List<Message> buildLlmMessages(CollectedLedger ledger, String safeFocus) {
        String systemPrompt = """
                你是「驾考直通车」经营治理简报分析助手。请严格基于给定 Fact-ID 权威账本提炼经营亮点、风险预警与下周期行动建议。
                严格要求：
                1. 仅输出单个 JSON 对象：
                   {
                     "headline": "一句客观精炼的本期经营总评（<=70字）",
                     "highlights": [{"title":"<=24字","detail":"<=110字","factIds":["F1"]}],
                     "risks": [{"title":"<=24字","detail":"<=110字","factIds":["F6"]}],
                     "actions": [{"priority":"P0|P1|P2","action":"<=90字","ownerHint":"<=20字","factIds":["F1"]}]
                   }
                2. highlights、risks、actions 各输出 2 到 3 条；每条必须至少引用 1 个给定账本中存在的 factIds，严禁在 headline/title/detail/action 正文中写出 F1、F2 等内部编号。
                3. 严禁虚构账本中不存在的姓名、数字、驾校名或承诺“系统已自动执行/修改/下架”等写操作。
                4. 严禁出现手机号、身份证号、邮箱、数据库表名或英文内部字段名。
                5. 禁止输出 <think> 思考过程或 JSON 以外的任何文字。
                """;
        StringBuilder user = new StringBuilder();
        user.append("范围：").append(ledger.scopeName()).append("（").append(ledger.scopeType()).append("）\n");
        user.append("周期：").append(ledger.periodLabel()).append("（").append(ledger.startDate()).append(" ~ ").append(ledger.endDate()).append("）\n");
        if (!safeFocus.isEmpty()) {
            user.append("管理员重点关注：").append(safeFocus).append('\n');
        }
        user.append("\n权威 Fact-ID 账本：\n");
        for (BriefFactItem f : ledger.facts()) {
            user.append("- [").append(f.factId()).append("] ").append(f.label())
                    .append("：本期 ").append(f.currentValue())
                    .append("，上期 ").append(f.previousValue())
                    .append("，变化 ").append(f.deltaText())
                    .append("；详情：").append(f.detail()).append('\n');
        }
        if (ledger.reviewTags() != null) {
            user.append("\n口碑标签快照：均星 ").append(ledger.reviewTags().avgStars())
                    .append("（").append(ledger.reviewTags().reviewCount()).append("条）")
                    .append("，优势：").append(ledger.reviewTags().pros())
                    .append("，待改善：").append(ledger.reviewTags().cons()).append('\n');
        }
        return List.of(new SystemMessage(systemPrompt), new UserMessage(user.toString()));
    }

    private Optional<OpsBriefVO> parseAndVerifyLlmBrief(
            String raw,
            CollectedLedger ledger,
            OpsBriefVO deterministic,
            String safeFocus,
            LocalDateTime now) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String stripped = StreamingThinkTagFilter.stripAll(raw).trim();
        String jsonText = extractJsonObject(stripped);
        if (jsonText.isEmpty()) {
            return Optional.empty();
        }
        try {
            JsonNode root = objectMapper.readTree(jsonText);
            if (root == null || !root.isObject()) {
                return Optional.empty();
            }

            Set<String> validFactIds = ledger.validFactIds();
            Set<String> knownEntities = buildKnownEntityNames(ledger);
            Set<String> allowedNumbers = buildAllowedNumbers(ledger);
            int periodDays = ledger.periodDays();

            String rawHeadline = normalizeLlmRawText(root.path("headline").asText(""), 90);
            String headline = (!rawHeadline.isEmpty()
                    && isSafeLlmSlot(rawHeadline, knownEntities, allowedNumbers, periodDays, false))
                    ? rawHeadline
                    : deterministic.headline();

            List<BriefPointVO> llmHighlights = parseSafePoints(
                    root.path("highlights"), validFactIds, knownEntities, allowedNumbers, periodDays);
            List<BriefPointVO> llmRisks = parseSafePoints(
                    root.path("risks"), validFactIds, knownEntities, allowedNumbers, periodDays);
            List<BriefActionVO> llmActions = parseSafeActions(
                    root.path("actions"), validFactIds, knownEntities, allowedNumbers, periodDays);

            // If zero LLM highlights/risks/actions passed Fact-ID + numeric + safety gates, truly fall back to RULE
            if (llmHighlights.isEmpty() && llmRisks.isEmpty() && llmActions.isEmpty()) {
                return Optional.empty();
            }

            List<BriefPointVO> highlights = llmHighlights.isEmpty() ? deterministic.highlights() : llmHighlights;
            List<BriefPointVO> risks = llmRisks.isEmpty() ? deterministic.risks() : llmRisks;
            List<BriefActionVO> actions = llmActions.isEmpty() ? deterministic.actions() : llmActions;

            String markdown = assembleAuthoritativeMarkdown(ledger, headline, highlights, risks, actions, safeFocus);
            return Optional.of(new OpsBriefVO(
                    ledger.scopeType(),
                    ledger.scopeName(),
                    ledger.periodType(),
                    ledger.periodDays(),
                    ledger.periodLabel(),
                    ledger.startDate(),
                    ledger.endDate(),
                    headline,
                    ledger.facts(),
                    highlights,
                    risks,
                    actions,
                    ledger.reviewTags(),
                    markdown,
                    OpsBriefVO.SOURCE_LLM,
                    false,
                    0,
                    now));
        } catch (Exception ex) {
            log.warn("ops_brief_llm_json_parse_failed errorType={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private List<BriefPointVO> parseSafePoints(
            JsonNode node,
            Set<String> validFactIds,
            Set<String> knownEntities,
            Set<String> allowedNumbers,
            int periodDays) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<BriefPointVO> out = new ArrayList<>();
        for (JsonNode item : node) {
            String title = normalizeLlmRawText(item.path("title").asText(""), 40);
            String detail = normalizeLlmRawText(item.path("detail").asText(""), 160);
            List<String> factIds = normalizeFactIds(item.path("factIds"), validFactIds);
            if (title.isEmpty() || detail.isEmpty() || factIds.isEmpty()) {
                continue;
            }
            if (!isSafeLlmSlot(title + " " + detail, knownEntities, allowedNumbers, periodDays, false)) {
                continue;
            }
            out.add(new BriefPointVO(title, detail, factIds));
            if (out.size() >= 4) {
                break;
            }
        }
        return out;
    }

    private List<BriefActionVO> parseSafeActions(
            JsonNode node,
            Set<String> validFactIds,
            Set<String> knownEntities,
            Set<String> allowedNumbers,
            int periodDays) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<BriefActionVO> out = new ArrayList<>();
        for (JsonNode item : node) {
            String priorityRaw = item.path("priority").asText("P1").trim().toUpperCase(Locale.ROOT);
            String priority = VALID_PRIORITIES.contains(priorityRaw) ? priorityRaw : "P1";
            String action = normalizeLlmRawText(item.path("action").asText(""), 130);
            String ownerHint = normalizeLlmRawText(item.path("ownerHint").asText(""), 30);
            List<String> factIds = normalizeFactIds(item.path("factIds"), validFactIds);
            if (action.isEmpty() || factIds.isEmpty()) {
                continue;
            }
            if (ownerHint.isEmpty()) {
                ownerHint = "运营负责人";
            }
            if (!isSafeLlmSlot(action + " " + ownerHint, knownEntities, allowedNumbers, periodDays, true)) {
                continue;
            }
            out.add(new BriefActionVO(priority, action, ownerHint, factIds));
            if (out.size() >= 4) {
                break;
            }
        }
        return out;
    }

    private static Set<String> buildAllowedNumbers(CollectedLedger ledger) {
        Set<String> allowed = new LinkedHashSet<>(SAFE_GENERAL_NUMBERS);
        if (ledger.periodDays() > 0) {
            allowed.add(String.valueOf(ledger.periodDays()));
        }
        Integer period = ledger.periodDays() > 0 ? ledger.periodDays() : null;
        for (BriefFactItem f : ledger.facts()) {
            if (f == null) {
                continue;
            }
            collectAllowedNumbersFromText(f.currentValue(), period, allowed);
            collectAllowedNumbersFromText(f.previousValue(), period, allowed);
            collectAllowedNumbersFromText(f.deltaText(), period, allowed);
            collectAllowedNumbersFromText(f.detail(), period, allowed);
        }
        if (ledger.reviewTags() != null) {
            collectAllowedNumbersFromText(String.valueOf(ledger.reviewTags().avgStars()), period, allowed);
            collectAllowedNumbersFromText(String.valueOf(ledger.reviewTags().reviewCount()), period, allowed);
            collectAllowedNumbersFromText(ledger.reviewTags().summaryText(), period, allowed);
        }
        return allowed;
    }

    private static void collectAllowedNumbersFromText(
            @Nullable String text,
            @Nullable Integer periodDays,
            Set<String> target) {
        if (text == null || text.isBlank()) {
            return;
        }
        Set<String> extracted = new LinkedHashSet<>();
        FactCatalog.extractNumbersInto(text, extracted);
        for (String num : NarrativeVerifier.numbersInText(text, periodDays)) {
            String key = FactCatalog.normalizeNumber(num);
            if (!key.isEmpty()) {
                extracted.add(key);
            }
        }
        for (String key : extracted) {
            if (key == null || key.isEmpty()) {
                continue;
            }
            target.add(key);
            if (key.startsWith("-") && key.length() > 1) {
                target.add(key.substring(1));
            }
        }
    }

    private static boolean isSafeLlmSlot(
            String text,
            Set<String> knownEntities,
            Set<String> allowedNumbers,
            int periodDays,
            boolean allowActionSlaNumbers) {
        if (text == null || text.isBlank()) {
            return false;
        }
        // 1. Reject any sensitive data / PII / credential / SQL / stacktrace leak outright instead of silently masking
        if (!RoleAgentSensitiveDataPolicy.redactModelText(text).equals(text)) {
            return false;
        }
        // 2. Reject raw DB table name leak (biz_* / sys_*)
        if (RAW_TABLE_NAME.matcher(text).find()) {
            return false;
        }
        // 3. Reject AI write-operation self-execution claims & fabricated person names
        if (!NarrativeVerifier.factGroundedSafetyViolation(text, knownEntities).isEmpty()) {
            return false;
        }
        // 4. Reject fabricated business numbers outside the authoritative Fact-ID ledger
        Integer period = periodDays > 0 ? periodDays : null;
        for (String num : NarrativeVerifier.numbersInText(text, period)) {
            String key = FactCatalog.normalizeNumber(num);
            if (key.isEmpty()) {
                continue;
            }
            String absKey = key.startsWith("-") && key.length() > 1 ? key.substring(1) : key;
            if (allowedNumbers.contains(key) || allowedNumbers.contains(absKey)) {
                continue;
            }
            if (allowActionSlaNumbers && SAFE_ACTION_SLA_NUMBERS.contains(absKey)) {
                continue;
            }
            return false;
        }
        return true;
    }

    private static String trendDownAdviceFor(String factId) {
        return switch (factId == null ? "" : factId) {
            case "F1" -> "需核查招生渠道曝光与待审线索跟进转化。";
            case "F2" -> "需核查可约时段供给与学员约车活跃度。";
            case "F3" -> "需核查教练排班出勤与实操课时登记衔接。";
            case "F4" -> "需核查学员考前模考达标进度与约考节奏。";
            case "F5" -> "建议提醒在培学员保持规律刷题与全真模拟频次。";
            case "F6" -> "建议在结业与练车节点主动引导学员提交真实评价。";
            case "F7" -> "需持续关注平台新用户拉新渠道与活跃留存。";
            default -> "建议结合明细核查周期波动原因并做好跟进。";
        };
    }

    private static String normalizeLlmRawText(@Nullable String raw, int maxCodePoints) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String stripped = StreamingThinkTagFilter.stripAll(raw);
        String noFactRefs = stripped
                .replaceAll("[（(]\\s*(?:依据|见|参考)?\\s*[:：]?\\s*F\\d+(?:\\s*[-–~、,，/与和及]\\s*F?\\d+)*\\s*[）)]", "")
                .replaceAll("(?<![A-Za-z0-9_])F\\d+(?:\\s*[-–~、,，/]\\s*F\\d+)*(?![A-Za-z0-9_])", "");
        String compact = noFactRefs.replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").trim();
        return ChatMessageService.truncateCodePoints(compact, maxCodePoints);
    }

    private static List<String> normalizeFactIds(JsonNode arrayNode, Set<String> validFactIds) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (JsonNode el : arrayNode) {
            String raw = el.asText("").trim().replace("[", "").replace("]", "").toUpperCase(Locale.ROOT);
            if (validFactIds.contains(raw)) {
                out.add(raw);
            }
        }
        return List.copyOf(out);
    }

    private static Set<String> buildKnownEntityNames(CollectedLedger ledger) {
        Set<String> names = new LinkedHashSet<>();
        if (ledger.scopeName() != null && !ledger.scopeName().isBlank()) {
            names.add(ledger.scopeName());
        }
        return names;
    }

    /**
     * 确定性权威 Markdown 装配：所有指标表数值 100% 源自 {@code ledger.facts()}。
     */
    private static String assembleAuthoritativeMarkdown(
            CollectedLedger ledger,
            String headline,
            List<BriefPointVO> highlights,
            List<BriefPointVO> risks,
            List<BriefActionVO> actions,
            String safeFocus) {
        StringBuilder md = new StringBuilder();
        md.append("# ").append(ledger.scopeName()).append(" · ").append(ledger.periodLabel()).append("\n\n");
        md.append("> 统计周期：`").append(ledger.startDate()).append("` 至 `").append(ledger.endDate())
                .append("`（").append(ledger.periodDays()).append(" 天自然日环比）");
        if (!safeFocus.isEmpty()) {
            md.append(" ｜ 重点关注：").append(safeFocus);
        }
        md.append("\n\n");
        md.append("**总览结论**：").append(headline).append("\n\n");

        md.append("## 一、核心指标环比账本（Fact-ID 锚定）\n\n");
        md.append("| Fact-ID | 指标 | 本周期 | 上周期 | 环比变化 | 业务明细 |\n");
        md.append("| :--- | :--- | :--- | :--- | :--- | :--- |\n");
        for (BriefFactItem f : ledger.facts()) {
            md.append("| `").append(f.factId()).append("` | ")
                    .append(escapePipe(f.label())).append(" | ")
                    .append(escapePipe(f.currentValue())).append(" | ")
                    .append(escapePipe(f.previousValue())).append(" | ")
                    .append(escapePipe(f.deltaText())).append(" | ")
                    .append(escapePipe(f.detail())).append(" |\n");
        }
        md.append("\n");

        md.append("## 二、经营亮点\n\n");
        for (BriefPointVO h : highlights) {
            md.append("- **").append(h.title()).append("** ").append(formatFactBadges(h.factIds()))
                    .append("：").append(h.detail()).append("\n");
        }
        md.append("\n");

        md.append("## 三、风险预警\n\n");
        for (BriefPointVO r : risks) {
            md.append("- **").append(r.title()).append("** ").append(formatFactBadges(r.factIds()))
                    .append("：").append(r.detail()).append("\n");
        }
        md.append("\n");

        md.append("## 四、下周期行动建议\n\n");
        for (BriefActionVO a : actions) {
            md.append("- **[").append(a.priority()).append("]** ").append(a.action())
                    .append("（建议责任角色：").append(a.ownerHint()).append("） ")
                    .append(formatFactBadges(a.factIds())).append("\n");
        }
        md.append("\n");

        if (ledger.reviewTags() != null) {
            md.append("## 五、口碑标签快照\n\n");
            md.append("- 累计有效评价：").append(ledger.reviewTags().reviewCount())
                    .append(" 条，综合均星：").append(ledger.reviewTags().avgStars()).append(" 星\n");
            if (!ledger.reviewTags().pros().isEmpty()) {
                md.append("- 正向高频标签：").append(String.join("、", ledger.reviewTags().pros())).append("\n");
            }
            if (!ledger.reviewTags().cons().isEmpty()) {
                md.append("- 待改善标签：").append(String.join("、", ledger.reviewTags().cons())).append("\n");
            }
            if (ledger.reviewTags().summaryText() != null && !ledger.reviewTags().summaryText().isBlank()) {
                md.append("- 口碑摘要：").append(ledger.reviewTags().summaryText()).append("\n");
            }
        }
        return md.toString();
    }

    private static String formatFactBadges(List<String> factIds) {
        if (factIds == null || factIds.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < factIds.size(); i++) {
            if (i > 0) sb.append(' ');
            sb.append('`').append(factIds.get(i)).append('`');
        }
        return sb.toString();
    }

    private Optional<OpsBriefVO> getFromCache(String key, String expectedFingerprint) {
        Instant now = clock.instant();
        synchronized (lruCache) {
            CachedBrief entry = lruCache.get(key);
            if (entry == null) {
                return Optional.empty();
            }
            if (now.isAfter(entry.expiresAt()) || !Objects.equals(expectedFingerprint, entry.factFingerprint())) {
                lruCache.remove(key);
                return Optional.empty();
            }
            return Optional.of(entry.brief());
        }
    }

    private void putInCache(String key, String factFingerprint, OpsBriefVO brief) {
        Instant expiresAt = clock.instant().plusSeconds(properties.boundedCacheTtlSeconds());
        synchronized (lruCache) {
            lruCache.put(key, new CachedBrief(factFingerprint, brief, expiresAt));
        }
    }

    private int tryAcquireRefreshCooldown(String key) {
        int cooldown = properties.boundedRefreshCooldownSeconds();
        if (cooldown <= 0) {
            return 0;
        }
        Instant now = clock.instant();
        AtomicInteger remainingOut = new AtomicInteger(0);
        refreshCooldowns.compute(key, (k, existing) -> {
            if (existing != null) {
                long elapsed = Duration.between(existing, now).getSeconds();
                if (elapsed < cooldown) {
                    remainingOut.set((int) Math.max(1L, cooldown - elapsed));
                    return existing;
                }
            }
            return now;
        });
        if (refreshCooldowns.size() > COOLDOWN_CLEANUP_THRESHOLD) {
            Instant cutoff = now.minusSeconds(cooldown);
            refreshCooldowns.entrySet().removeIf(e -> e.getValue().isBefore(cutoff));
        }
        return remainingOut.get();
    }

    @Nullable
    private ResolvedClient resolveModelClient(String roleCode) {
        Duration timeout = Duration.ofMillis(properties.boundedLlmTimeoutMs());
        if (agentModelResolver != null && clientCache != null) {
            try {
                ResolvedAgentModelConfig baseCfg = agentModelResolver.resolve(roleCode);
                if (baseCfg != null) {
                    ResolvedAgentModelConfig routed = finopsModelTierRouter != null
                            ? finopsModelTierRouter.resolveForFeature(baseCfg, FinopsFeatureCode.OPS_BRIEF)
                            : baseCfg;
                    ChatModel model = clientCache.getOrCreate(routed, timeout);
                    if (model != null) {
                        return new ResolvedClient(routed, baseCfg, model);
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("ops_brief_role_model_resolve_failed role={} errorType={}, falling back to HOME_CHAT",
                        roleCode, ex.getClass().getSimpleName());
            }
        }
        if (homeChatModelResolver != null) {
            try {
                HomeChatModelResolver.ResolvedHomeChatClient fallback =
                        homeChatModelResolver.resolveChatModel(timeout);
                if (fallback != null && fallback.chatModel() != null && fallback.config() != null) {
                    ResolvedAgentModelConfig baseCfg = fallback.config();
                    ResolvedAgentModelConfig routed = finopsModelTierRouter != null
                            ? finopsModelTierRouter.resolveForFeature(baseCfg, FinopsFeatureCode.OPS_BRIEF)
                            : baseCfg;
                    boolean changed = !Objects.equals(routed.modelName(), baseCfg.modelName());
                    ChatModel model = (changed && clientCache != null)
                            ? clientCache.getOrCreate(routed, timeout)
                            : fallback.chatModel();
                    return new ResolvedClient(routed, baseCfg, model);
                }
            } catch (RuntimeException ex) {
                log.warn("ops_brief_home_model_fallback_failed errorType={}", ex.getClass().getSimpleName());
            }
        }
        return null;
    }

    private String callModelWithFallbackOptions(
            String roleCode,
            @Nullable Long userId,
            @Nullable Long schoolId,
            ResolvedClient client,
            List<Message> messages) {
        ResolvedAgentModelConfig cfg = client.config();
        boolean dashScopeCompat = cfg.provider() == AgentModelProvider.OPENAI_COMPATIBLE
                && cfg.baseUrl() != null
                && cfg.baseUrl().toLowerCase(Locale.ROOT).contains("dashscope.aliyuncs.com");
        ChatOptions structuredOpts = FactGroundedAuthorOptions.buildStructuredOptions(
                cfg.provider(), cfg.modelName(), dashScopeCompat);
        Prompt activePrompt = new Prompt(messages, structuredOpts);
        long startedAt = System.nanoTime();
        ChatResponse response;
        try {
            response = client.chatModel().call(activePrompt);
        } catch (RuntimeException ex) {
            if (FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(ex)) {
                ChatOptions plainOpts = FactGroundedAuthorOptions.buildPlainFallbackOptions(
                        cfg.provider(), cfg.modelName());
                activePrompt = new Prompt(messages, plainOpts);
                response = client.chatModel().call(activePrompt);
            } else {
                throw ex;
            }
        }
        if (finopsUsageService != null) {
            long durationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(Math.max(0L, System.nanoTime() - startedAt));
            finopsUsageService.recordChatCall(
                    roleCode,
                    userId,
                    schoolId,
                    FinopsFeatureCode.OPS_BRIEF,
                    null,
                    cfg,
                    client.baseConfig(),
                    FinopsTierLevel.FLAGSHIP.name(),
                    activePrompt,
                    response,
                    null,
                    durationMs);
        }
        return extractText(response);
    }

    private static String sanitizeText(@Nullable String raw, int maxCodePoints) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String stripped = StreamingThinkTagFilter.stripAll(raw);
        String redacted = RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(stripped));
        String compact = redacted.replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").trim();
        return ChatMessageService.truncateCodePoints(compact, maxCodePoints);
    }

    private static String escapePipe(@Nullable String s) {
        return s == null ? "" : s.replace("|", "\\|");
    }

    private static String extractText(@Nullable ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    private static String extractJsonObject(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return "";
        }
        return text.substring(start, end + 1);
    }

    private static String sha256Short(String text) {
        if (text == null || text.isEmpty()) {
            return "none";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String hex = HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
            return hex.substring(0, 16);
        } catch (NoSuchAlgorithmException ex) {
            return Integer.toHexString(text.hashCode());
        }
    }

    private LocalDateTime nowLocal() {
        return LocalDateTime.ofInstant(clock.instant(), clock.getZone());
    }

    private record ResolvedScope(String roleCode, String scopeType, @Nullable Long schoolId, String scopeName) {
    }

    private record ResolvedClient(
            ResolvedAgentModelConfig config,
            ResolvedAgentModelConfig baseConfig,
            ChatModel chatModel) {
    }

    private record CachedBrief(String factFingerprint, OpsBriefVO brief, Instant expiresAt) {
    }
}
