package com.jiakao.ydt.venueai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.l2.grounded.FactGroundedAuthorOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup.DocumentSnippet;
import com.jiakao.ydt.entity.BizExamRoute;
import com.jiakao.ydt.entity.BizExamVenue;
import com.jiakao.ydt.examai.service.StreamingThinkTagFilter;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.mapper.BizExamRouteMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.venueai.config.VenueTipsProperties;
import com.jiakao.ydt.venueai.dto.VenueRouteTipsRequest;
import com.jiakao.ydt.venueai.dto.VenueRouteTipsVO;
import com.jiakao.ydt.venueai.dto.VenueRouteTipsVO.PitfallItem;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 考场线路 AI 3 分钟避坑清单核心服务（#6A）。
 *
 * <p>特性：先查 DB 校验线路存在（404）再入单飞锁；严禁注入 {@code BizExamVenue.phone}；
 * 162 号令科二/科三确定性避坑底座 + 可选文档 RAG + {@code HomeChatModelResolver} 精炼；
 * Redis 30s 熔断 + 本地有界 LRU + {@code (userId, routeId)} 30s 原子强制刷新冷却。</p>
 */
@Service
public class VenueRouteTipsService {

    private static final Logger log = LoggerFactory.getLogger(VenueRouteTipsService.class);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int COOLDOWN_CLEANUP_THRESHOLD = 2_000;

    private final BizExamRouteMapper routeMapper;
    private final BizExamVenueMapper venueMapper;
    private final VenueRouteTipsCache cache;
    @Nullable
    private final DocumentRagSnippetLookup ragSnippetLookup;
    @Nullable
    private final HomeChatModelResolver homeChatModelResolver;
    private final VenueTipsProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final ConcurrentHashMap<Long, CompletableFuture<VenueRouteTipsVO>> inFlight = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> refreshCooldowns = new ConcurrentHashMap<>();
    @Autowired(required = false)
    private FinopsBudgetGuard finopsBudgetGuard;
    @Autowired(required = false)
    private FinopsUsageService finopsUsageService;
    @Autowired(required = false)
    private FinopsModelTierRouter finopsModelTierRouter;
    @Autowired(required = false)
    private AgentModelClientCache finopsClientCache;

    @Autowired
    public VenueRouteTipsService(
            BizExamRouteMapper routeMapper,
            BizExamVenueMapper venueMapper,
            VenueRouteTipsCache cache,
            ObjectProvider<DocumentRagSnippetLookup> ragSnippetLookupProvider,
            ObjectProvider<HomeChatModelResolver> homeChatModelResolverProvider,
            VenueTipsProperties properties,
            ObjectMapper objectMapper) {
        this(
                routeMapper,
                venueMapper,
                cache,
                ragSnippetLookupProvider == null ? null : ragSnippetLookupProvider.getIfAvailable(),
                homeChatModelResolverProvider == null ? null : homeChatModelResolverProvider.getIfAvailable(),
                properties,
                objectMapper,
                Clock.system(SHANGHAI_ZONE));
    }

    public VenueRouteTipsService(
            BizExamRouteMapper routeMapper,
            BizExamVenueMapper venueMapper,
            VenueRouteTipsCache cache,
            @Nullable DocumentRagSnippetLookup ragSnippetLookup,
            @Nullable HomeChatModelResolver homeChatModelResolver,
            VenueTipsProperties properties,
            ObjectMapper objectMapper,
            @Nullable Clock clock) {
        this.routeMapper = Objects.requireNonNull(routeMapper, "routeMapper");
        this.venueMapper = Objects.requireNonNull(venueMapper, "venueMapper");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.ragSnippetLookup = ragSnippetLookup;
        this.homeChatModelResolver = homeChatModelResolver;
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    public VenueRouteTipsVO getRouteTips(SecurityUser user, Long routeId, @Nullable VenueRouteTipsRequest request) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "未登录");
        }
        if (routeId == null || routeId <= 0) {
            throw new BusinessException(400, "考场线路 ID 无效");
        }

        // 先查 DB 确认线路存在再上单飞锁，防止非法 ID 污染锁表
        BizExamRoute route = routeMapper.selectById(routeId);
        if (route == null) {
            throw new BusinessException(404, "考场线路不存在");
        }
        BizExamVenue venue = route.getVenueId() == null ? null : venueMapper.selectById(route.getVenueId());

        RouteFactContext ctx = buildSafeContext(route, venue);

        if (!properties.isEnabled()) {
            return buildDeterministicTips(ctx, List.of(), nowLocal());
        }

        boolean forceRefresh = request != null && request.isForceRefresh();
        if (!forceRefresh) {
            Optional<VenueRouteTipsVO> cached = cache.get(routeId, ctx.contentHash());
            if (cached.isPresent()) {
                return cached.get().withCacheMetadata(true, 0);
            }
        } else {
            int remaining = tryAcquireRefreshCooldown(user.getId(), routeId);
            if (remaining > 0) {
                Optional<VenueRouteTipsVO> cached = cache.get(routeId, ctx.contentHash());
                if (cached.isPresent()) {
                    return cached.get().withCacheMetadata(true, remaining);
                }
                return buildDeterministicTips(ctx, List.of(), nowLocal()).withCacheMetadata(false, remaining);
            }
        }

        return computeWithSingleFlight(user, routeId, ctx);
    }

    private VenueRouteTipsVO computeWithSingleFlight(SecurityUser user, Long routeId, RouteFactContext ctx) {
        CompletableFuture<VenueRouteTipsVO> created = new CompletableFuture<>();
        CompletableFuture<VenueRouteTipsVO> existing = inFlight.putIfAbsent(routeId, created);
        if (existing != null) {
            long waitMs = properties.boundedLlmTimeoutMs() + 1_000L;
            try {
                VenueRouteTipsVO shared = existing.get(waitMs, TimeUnit.MILLISECONDS);
                if (shared != null) {
                    return shared.withCacheMetadata(true, 0);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (Exception ex) {
                log.debug("venue_tips_singleflight_wait_fallback routeId={} errorType={}",
                        routeId, ex.getClass().getSimpleName());
            }
            return buildDeterministicTips(ctx, List.of(), nowLocal());
        }

        VenueRouteTipsVO result = null;
        try {
            result = generateFresh(user, ctx);
            if (VenueRouteTipsVO.SOURCE_LLM.equals(result.source()) || !properties.isLlmEnabled()) {
                cache.put(routeId, ctx.contentHash(), result);
            }
            created.complete(result);
            return result;
        } catch (Throwable ex) {
            log.warn("venue_tips_generate_unexpected_error routeId={} errorType={}",
                    routeId, ex.getClass().getSimpleName());
            VenueRouteTipsVO fallback = buildDeterministicTips(ctx, List.of(), nowLocal());
            created.complete(fallback);
            return fallback;
        } finally {
            if (!created.isDone()) {
                created.complete(result != null ? result : buildDeterministicTips(ctx, List.of(), nowLocal()));
            }
            inFlight.remove(routeId, created);
        }
    }

    private VenueRouteTipsVO generateFresh(SecurityUser user, RouteFactContext ctx) {
        List<DocumentSnippet> snippets = fetchRagSnippets(ctx);
        LocalDateTime now = nowLocal();
        VenueRouteTipsVO baseline = buildDeterministicTips(ctx, snippets, now);

        if (!properties.isLlmEnabled() || homeChatModelResolver == null) {
            return baseline;
        }

        if (finopsBudgetGuard != null) {
            BudgetCheckResult budget = finopsBudgetGuard.checkAndRecordBlocked(
                    FinopsFeatureCode.VENUE_TIPS,
                    user.getRoleCode(),
                    user.getId(),
                    user.getSchoolId(),
                    null,
                    "OPENAI_COMPATIBLE",
                    "default",
                    FinopsTierLevel.LIGHT.name());
            if (budget.blocked()) {
                return baseline;
            }
        }

        HomeChatModelResolver.ResolvedHomeChatClient client = resolveHomeChatClient();
        if (client == null) {
            return baseline;
        }

        try {
            String raw = callModelWithFallbackOptions(user, client, buildMessages(ctx, baseline, snippets));
            Optional<VenueRouteTipsVO> refined = parseLlmOutput(raw, ctx, baseline, now);
            return refined.orElse(baseline);
        } catch (RuntimeException ex) {
            log.warn("venue_tips_llm_failed routeId={} errorType={}",
                    ctx.routeId(), ex.getClass().getSimpleName());
            return baseline;
        }
    }

    private List<DocumentSnippet> fetchRagSnippets(RouteFactContext ctx) {
        if (ragSnippetLookup == null) {
            return List.of();
        }
        String query = (ctx.venueName() + " " + ctx.routeName() + " " + ctx.routeDesc()).trim();
        Integer ragSubject = switch (ctx.subjectHint()) {
            case "SUBJECT2" -> 2;
            case "SUBJECT3" -> 3;
            default -> null;
        };
        return ragSnippetLookup.lookup(query, ragSubject, properties.boundedRagTimeoutMs());
    }

    @Nullable
    private HomeChatModelResolver.ResolvedHomeChatClient resolveHomeChatClient() {
        try {
            HomeChatModelResolver.ResolvedHomeChatClient client = homeChatModelResolver.resolveChatModel(
                    Duration.ofMillis(properties.boundedLlmTimeoutMs()));
            if (client != null && client.chatModel() != null && client.config() != null) {
                return client;
            }
        } catch (RuntimeException ex) {
            log.warn("venue_tips_model_resolve_failed errorType={}", ex.getClass().getSimpleName());
        }
        return null;
    }

    private String callModelWithFallbackOptions(
            SecurityUser user,
            HomeChatModelResolver.ResolvedHomeChatClient client,
            List<Message> messages) {
        ResolvedAgentModelConfig baseCfg = client.config();
        ResolvedAgentModelConfig cfg = finopsModelTierRouter != null
                ? finopsModelTierRouter.resolveForFeature(baseCfg, FinopsFeatureCode.VENUE_TIPS)
                : baseCfg;
        boolean routed = cfg != null && baseCfg != null && !Objects.equals(cfg.modelName(), baseCfg.modelName());
        ChatModel chatModel = (routed && finopsClientCache != null)
                ? finopsClientCache.getOrCreate(cfg, Duration.ofMillis(properties.boundedLlmTimeoutMs()))
                : client.chatModel();

        boolean dashScopeCompat = cfg.provider() == AgentModelProvider.OPENAI_COMPATIBLE
                && cfg.baseUrl() != null
                && cfg.baseUrl().toLowerCase(Locale.ROOT).contains("dashscope.aliyuncs.com");
        ChatOptions structuredOpts = FactGroundedAuthorOptions.buildStructuredOptions(
                cfg.provider(), cfg.modelName(), dashScopeCompat);
        Prompt activePrompt = new Prompt(messages, structuredOpts);
        long startedAt = System.nanoTime();
        ChatResponse response;
        try {
            response = chatModel.call(activePrompt);
        } catch (RuntimeException ex) {
            if (FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(ex)) {
                ChatOptions plainOpts = FactGroundedAuthorOptions.buildPlainFallbackOptions(
                        cfg.provider(), cfg.modelName());
                activePrompt = new Prompt(messages, plainOpts);
                response = chatModel.call(activePrompt);
            } else {
                throw ex;
            }
        }
        if (finopsUsageService != null) {
            long durationMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, System.nanoTime() - startedAt));
            finopsUsageService.recordChatCall(
                    user.getRoleCode(),
                    user.getId(),
                    user.getSchoolId(),
                    FinopsFeatureCode.VENUE_TIPS,
                    null,
                    cfg,
                    baseCfg,
                    FinopsTierLevel.LIGHT.name(),
                    activePrompt,
                    response,
                    null,
                    durationMs);
        }
        return extractText(response);
    }

    private List<Message> buildMessages(
            RouteFactContext ctx,
            VenueRouteTipsVO baseline,
            List<DocumentSnippet> snippets) {
        String systemPrompt = """
                你是「驾考直通车」实操考场 AI 陪练教练，精通公安部 162 号令科目二/科目三考试扣分标准。
                请结合给定的考场线路描述与知识库片段，为考生提炼一份 3 分钟考前避坑清单。
                严格要求：
                1. 仅输出单个 JSON 对象，格式如下：
                   {
                     "summary": "一句凝练的本线路核心通关提醒（40-100字）",
                     "pitfalls": [
                       {
                         "title": "高频失分点标题（<=24字）",
                         "severity": "HIGH|MEDIUM|LOW",
                         "actionTip": "可落地的实操动作要领（<=90字）",
                         "deductionHint": "对应 162 号令扣分后果（<=40字）"
                       }
                     ],
                     "preExamChecklist": ["上车前检查项1", "上车前检查项2"]
                   }
                2. pitfalls 输出 3 到 5 条，preExamChecklist 输出 3 到 4 条。
                3. 严禁虚构不存在的地标或电话号码，严禁出现手机号、身份证号、邮箱、数据库表名或英文内部字段名。
                4. 禁止输出 <think> 思考过程或 JSON 以外的任何文字。
                """;
        StringBuilder user = new StringBuilder();
        user.append("考场名称：").append(ctx.venueName()).append('\n');
        if (!ctx.venueRegion().isEmpty()) {
            user.append("所在区域：").append(ctx.venueRegion()).append('\n');
        }
        if (!ctx.venueAddress().isEmpty()) {
            user.append("考场地址：").append(ctx.venueAddress()).append('\n');
        }
        user.append("线路名称：").append(ctx.routeName()).append('\n');
        user.append("推断科目：").append(subjectCn(ctx.subjectHint())).append('\n');
        user.append("线路描述：").append(ctx.routeDesc().isEmpty() ? "暂无详细路况文字描述，请结合本科目常规高频失分点给出针对性提示" : ctx.routeDesc()).append('\n');
        user.append("是否有高德轨迹锚点：").append(ctx.hasRoutePath() ? "是" : "否").append('\n');
        if (!snippets.isEmpty()) {
            user.append("\n知识库参考片段：\n");
            for (int i = 0; i < snippets.size(); i++) {
                DocumentSnippet s = snippets.get(i);
                user.append(i + 1).append(". [").append(s.title()).append("] ").append(s.summary()).append('\n');
            }
        }
        user.append("\n确定性初筛要点参考：\n");
        for (PitfallItem item : baseline.pitfalls()) {
            user.append("- ").append(item.title()).append("（").append(item.deductionHint()).append("）\n");
        }
        return List.of(new SystemMessage(systemPrompt), new UserMessage(user.toString()));
    }

    private Optional<VenueRouteTipsVO> parseLlmOutput(
            String raw,
            RouteFactContext ctx,
            VenueRouteTipsVO baseline,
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
            String summary = cleanAndClamp(root.path("summary").asText(""), 160);
            if (summary.isEmpty()) {
                summary = baseline.summary();
            }

            List<PitfallItem> pitfalls = new ArrayList<>();
            JsonNode pitfallsNode = root.path("pitfalls");
            if (pitfallsNode.isArray()) {
                for (JsonNode item : pitfallsNode) {
                    String title = cleanAndClamp(item.path("title").asText(""), 40);
                    String actionTip = cleanAndClamp(item.path("actionTip").asText(""), 140);
                    String deductionHint = cleanAndClamp(item.path("deductionHint").asText(""), 60);
                    String severity = normalizeSeverity(item.path("severity").asText("MEDIUM"));
                    if (title.isEmpty() || actionTip.isEmpty()) {
                        continue;
                    }
                    if (deductionHint.isEmpty()) {
                        deductionHint = "不符合 162 号令规范将扣分或直接不合格";
                    }
                    pitfalls.add(new PitfallItem(title, severity, actionTip, deductionHint));
                    if (pitfalls.size() >= 5) {
                        break;
                    }
                }
            }
            if (pitfalls.size() < 2) {
                return Optional.empty();
            }

            List<String> checklist = new ArrayList<>();
            JsonNode checklistNode = root.path("preExamChecklist");
            if (checklistNode.isArray()) {
                Set<String> seen = new LinkedHashSet<>();
                for (JsonNode item : checklistNode) {
                    String line = cleanAndClamp(item.asText(""), 80);
                    if (!line.isEmpty() && seen.add(line)) {
                        checklist.add(line);
                    }
                    if (checklist.size() >= 5) {
                        break;
                    }
                }
            }
            if (checklist.isEmpty()) {
                checklist = baseline.preExamChecklist();
            }

            return Optional.of(new VenueRouteTipsVO(
                    ctx.routeId(),
                    ctx.venueId(),
                    ctx.venueName(),
                    ctx.routeName(),
                    ctx.subjectHint(),
                    summary,
                    pitfalls,
                    checklist,
                    baseline.ragEvidence(),
                    VenueRouteTipsVO.SOURCE_LLM,
                    false,
                    0,
                    now));
        } catch (Exception ex) {
            log.warn("venue_tips_json_parse_failed routeId={} errorType={}",
                    ctx.routeId(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    VenueRouteTipsVO buildDeterministicTips(
            RouteFactContext ctx,
            List<DocumentSnippet> snippets,
            LocalDateTime now) {
        String combined = (ctx.routeName() + " " + ctx.routeDesc()).toLowerCase(Locale.ROOT);
        List<PitfallItem> pitfalls = new ArrayList<>();
        List<String> checklist;
        String summary;

        if ("SUBJECT2".equals(ctx.subjectHint())) {
            addIfContains(pitfalls, combined, new String[]{"倒库", "倒车入库"},
                    new PitfallItem("倒车入库压角线与车身出线", "HIGH",
                            "全程半联动压低车速，左后视镜下沿盖线打死方向，回正看车身与库边线平行即刻微调。",
                            "车身出线或倒库不入，直接扣 100 分"));
            addIfContains(pitfalls, combined, new String[]{"侧方", "侧方停车"},
                    new PitfallItem("侧方停车出库漏打左转向灯", "HIGH",
                            "进库看右后视镜库角消失即回正，左后轮压虚线打死左方向；出库前务必先开左转向灯保持 3 秒。",
                            "出库未按规定使用转向灯扣 10 分，压线扣 100 分"));
            addIfContains(pitfalls, combined, new String[]{"坡道", "半坡", "起步"},
                    new PitfallItem("坡道定点熄火或后溜超 30cm", "HIGH",
                            "上坡雨刮铆钉对准边线 30cm，起步慢抬离合至车身明显抖动再稳松刹车，防止后溜熄火。",
                            "后溜超 30cm 直接扣 100 分，熄火一次扣 10 分"));
            addIfContains(pitfalls, combined, new String[]{"直角", "转弯"},
                    new PitfallItem("直角转弯忘记提前开转向灯", "MEDIUM",
                            "进入前先开对应方向转向灯并靠外侧行驶，内侧门把手或引擎盖对准拐角点位迅速打死。",
                            "未按规定使用转向灯扣 10 分，车轮压角扣 100 分"));
            addIfContains(pitfalls, combined, new String[]{"曲线", "s弯", "s 弯"},
                    new PitfallItem("曲线行驶车速过快导致车轮压线", "MEDIUM",
                            "保持怠速慢行，左转看左车头角贴右边缘线，右转看右车头角贴左边缘线顺势微调。",
                            "任一车轮轧道路边缘线，直接扣 100 分"));

            List<PitfallItem> defaults = List.of(
                    new PitfallItem("离合半联动控制不稳导致中途停车", "HIGH",
                            "左脚脚后跟落地作支点，用前脚掌毫米级微调离合，保持人步行的匀速缓慢通过每个项目。",
                            "项目内中途停车超 2 秒每次扣 5 分，熄火扣 10 分"),
                    new PitfallItem("倒车入库压角线与中途扫线", "HIGH",
                            "调整座椅与后视镜至能清晰看到后轮门把手，入库修正遵循「哪边宽往哪边小幅修」。",
                            "车身出线或倒库不入，直接扣 100 分"),
                    new PitfallItem("坡道起步熄火与边距超 30cm", "HIGH",
                            "上坡提前稳住车身右侧 30cm 参照点，起步听发动机声低沉、车头微抬再松脚刹。",
                            "后溜大于 30cm 或超时 30 秒直接不合格"),
                    new PitfallItem("侧方与直角项目漏打转向灯", "MEDIUM",
                            "侧方出库、直角入弯前养成口念「先打灯再动轮」习惯，转弯后确认灯光回位。",
                            "不按规定使用转向灯每次扣 10 分"));
            fillDistinctPitfalls(pitfalls, defaults, 4);

            checklist = List.of(
                    "上车第一时间调好座椅前后与靠背角度，确保能轻松把离合踩到底",
                    "把左右后视镜下调至能看到前门把手与后轮眉，确保倒库/侧方点位清晰",
                    "系紧安全带、确认手刹状态与仪表无报警，起步先轻试半联动结合点",
                    "每个项目间留出缓冲区，等前车完全驶离项目区再进入");
            summary = "「" + ctx.routeName() + "」为科目二场地实操线路，核心通关关键是半联动稳速、后视镜点位精准以及侧方/直角转向灯不遗漏。";
        } else if ("SUBJECT3".equals(ctx.subjectHint())) {
            addIfContains(pitfalls, combined, new String[]{"学校", "人行", "斑马线", "公交", "车站"},
                    new PitfallItem("学校区域/人行横道/公交站未减速观察", "HIGH",
                            "看到蓝底学校或斑马线标志前 30 米松油门轻点刹车，车速压至 30km/h 以下并明显左右摆头观察。",
                            "不按规定减速或未礼让行人，直接扣 100 分"));
            addIfContains(pitfalls, combined, new String[]{"变道", "变更车道", "超车", "汇入"},
                    new PitfallItem("变更车道/超车转向灯不足 3 秒", "HIGH",
                            "语音播报后先开转向灯，心里默数「1001、1002、1003」确认后视镜安全后再平稳变道，一次只变一条车道。",
                            "转向灯不足 3 秒动方向或未观察后方，直接扣 100 分"));
            addIfContains(pitfalls, combined, new String[]{"直线", "主干道", "大道"},
                    new PitfallItem("直线行驶方向跑偏或死盯车头", "HIGH",
                            "进入前先把车身摆正，视线放远至前方 150 米，双手轻握方向盘，微调幅度严格控制在 5 度以内。",
                            "方向控制不稳、偏移超标直接扣 100 分"));
            addIfContains(pitfalls, combined, new String[]{"掉头", "转弯", "路口", "环岛", "红绿灯"},
                    new PitfallItem("路口转弯/掉头压实线或未礼让直行", "HIGH",
                            "提前 100 米开转向灯并降档减至 20km/h 以下，遇直行车辆或行人坚决停车礼让，绕过虚线再打满方向。",
                            "压实线、闯信号或抢行不礼让，直接扣 100 分"));
            addIfContains(pitfalls, combined, new String[]{"靠边", "停车", "终点"},
                    new PitfallItem("靠边停车距边线超 30cm 或流程颠倒", "HIGH",
                            "开右转向灯满 3 秒，雨刮骨对准路沿压低车速微调至 30cm 内，停稳后顺序执行：拉手刹→挂空挡→松脚→熄火→观察后方开门。",
                            "距边线超 50cm 或未拉手刹开门直接扣 100 分"));
            addIfContains(pitfalls, combined, new String[]{"加减挡", "挡位", "百米", "车速"},
                    new PitfallItem("加减挡低头看挡或挡速不匹配", "MEDIUM",
                            "平视前方凭手感换挡，1 挡不超 20km/h、2 挡 15-30km/h、3 挡 25-40km/h，换挡离合踩到底。",
                            "低头看挡扣 100 分，挡位与车速不匹配扣 10 分"));

            List<PitfallItem> defaults = List.of(
                    new PitfallItem("起步前模拟夜间灯光抢答或忘复位", "HIGH",
                            "务必等语音播报完毕后再操作（5 秒内完成），会车/跟车/有路灯用近光，超车/拱桥/急弯交替远近光，结束立即关闭所有灯光。",
                            "模拟灯光任意一项操作错误或超时，直接扣 100 分"),
                    new PitfallItem("变更车道与起步转向灯不足 3 秒", "HIGH",
                            "起步、变道、超车、掉头、靠边停车均需开启对应转向灯满 3 秒且观察后视镜后再动方向。",
                            "未开转向灯或少于 3 秒动方向，直接扣 100 分"),
                    new PitfallItem("学校/公交站/路口未点刹减速观察", "HIGH",
                            "提前留意路侧蓝底标志与路口斑马线，距标志 30 米轻踩刹车控速在 30km/h 以内并左右摆头观察。",
                            "未按规定减速或观察交通情况，直接扣 100 分"),
                    new PitfallItem("靠边停车超距或未拉手刹回空挡", "MEDIUM",
                            "右转向灯满 3 秒后小幅修方向贴紧路沿 30cm 内，停稳先拉手刹挂空挡再关闭转向灯和发动机。",
                            "超 30cm 扣 10 分，超 50cm 或未观察开门扣 100 分"));
            fillDistinctPitfalls(pitfalls, defaults, 4);

            checklist = List.of(
                    "上车前逆时针绕车一周，依次按压车尾与车头感应按钮并确认车门关严",
                    "调整座椅与内外后视镜、系好安全带，确认挡位在空挡、手刹拉紧",
                    "重点核对灯光总开关处于关闭/归零位且远光指示灯未亮，防模拟灯光首题挂科",
                    "听清语音播报完整内容再做动作，全程保持「灯满 3 秒、过口点刹、眼看远方」");
            summary = "「" + ctx.routeName() + "」为科目三道路考试线路，按 162 号令重点把控模拟灯光、转向灯满 3 秒、标志前点刹减速与规范靠边停车。";
        } else {
            pitfalls.add(new PitfallItem("上车准备与安全确认遗漏", "HIGH",
                    "上车后按「调座椅→调后视镜→系安全带→核对空挡/手刹/灯光」四步逐项确认，不抢指令。",
                    "未系安全带或未按规定完成起步准备，直接扣 100 分"));
            pitfalls.add(new PitfallItem("转向灯时长不足 3 秒或忘关回位", "HIGH",
                    "凡涉及起步、变道、转弯、靠边停车，先开灯默数 3 秒并观察后视镜后再动方向。",
                    "不按规定使用转向灯扣 10-100 分"));
            pitfalls.add(new PitfallItem("低速控车不稳与盲区观察不足", "MEDIUM",
                    "场地项目靠半联动稳速，道路路口提前松油备刹并明显左右摆头观察行人及非机动车。",
                    "压线、抢行或未按规定观察直接扣 100 分"));

            checklist = List.of(
                    "提前核对考场名称与候考区入场提示，带齐有效身份证件",
                    "上车逐项完成座椅、后视镜、安全带与挡位手刹检查",
                    "起步前确认仪表盘无故障报警且灯光处于初始关闭位");
            summary = "已结合「" + ctx.venueName() + " · " + ctx.routeName() + "」整理 162 号令通用实操避坑要点，建议考前重点核对灯光、转向灯时长与控速细节。";
        }

        List<String> ragTitles = snippets.stream()
                .map(DocumentSnippet::title)
                .filter(t -> t != null && !t.isBlank())
                .distinct()
                .toList();

        return new VenueRouteTipsVO(
                ctx.routeId(),
                ctx.venueId(),
                ctx.venueName(),
                ctx.routeName(),
                ctx.subjectHint(),
                summary,
                pitfalls,
                checklist,
                ragTitles,
                VenueRouteTipsVO.SOURCE_FALLBACK,
                false,
                0,
                now);
    }

    private int tryAcquireRefreshCooldown(Long userId, Long routeId) {
        int cooldown = properties.boundedRefreshCooldownSeconds();
        if (cooldown <= 0) {
            return 0;
        }
        Instant now = clock.instant();
        String key = userId + ":" + routeId;
        AtomicInteger remainingOut = new AtomicInteger(0);
        refreshCooldowns.compute(key, (k, existing) -> {
            if (existing != null) {
                long elapsedMs = Duration.between(existing, now).toMillis();
                long remainingMs = cooldown * 1000L - elapsedMs;
                if (remainingMs > 0L) {
                    remainingOut.set((int) Math.ceil(remainingMs / 1000.0));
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

    private RouteFactContext buildSafeContext(BizExamRoute route, @Nullable BizExamVenue venue) {
        Long venueId = venue != null && venue.getId() != null ? venue.getId() : route.getVenueId();
        // 严禁读取/注入 BizExamVenue.phone
        String venueName = cleanAndClamp(venue == null ? null : venue.getName(), 80);
        if (venueName.isEmpty()) {
            venueName = "实操考场";
        }
        String venueRegion = cleanAndClamp(venue == null ? null : venue.getRegion(), 60);
        String venueAddress = cleanAndClamp(venue == null ? null : venue.getAddress(), 120);
        String routeName = cleanAndClamp(route.getRouteName(), 80);
        if (routeName.isEmpty()) {
            routeName = "考试线路 #" + route.getId();
        }
        String routeDesc = cleanAndClamp(route.getRouteDesc(), 400);
        String pathJson = route.getRoutePathJson();
        boolean hasRoutePath = pathJson != null && !pathJson.isBlank()
                && pathJson.trim().startsWith("[") && pathJson.trim().length() > 4;

        String subjectHint = detectSubjectHint(venueName + " " + routeName + " " + routeDesc);
        String contentHash = sha256Hex(venueName + "|" + routeName + "|" + routeDesc + "|" + hasRoutePath);

        return new RouteFactContext(
                route.getId(),
                venueId,
                venueName,
                venueRegion,
                venueAddress,
                routeName,
                routeDesc,
                hasRoutePath,
                subjectHint,
                contentHash);
    }

    static String detectSubjectHint(String text) {
        if (text == null || text.isBlank()) {
            return "GENERAL";
        }
        String lower = text.toLowerCase(Locale.ROOT);
        boolean explicitS2 = containsAny(lower, "科目二", "科二");
        boolean explicitS3 = containsAny(lower, "科目三", "科三");
        if (explicitS2 && !explicitS3) {
            return "SUBJECT2";
        }
        if (explicitS3 && !explicitS2) {
            return "SUBJECT3";
        }
        boolean mentionsS2 = explicitS2 || containsAny(lower,
                "倒车入库", "倒库", "侧方停车", "侧方", "坡道定点", "半坡", "直角转弯", "曲线行驶", "s弯", "场地考");
        boolean mentionsS3 = explicitS3 || containsAny(lower,
                "直线行驶", "变更车道", "变道", "超车", "靠边停车", "加减挡", "百米", "学校区域", "公交站", "路考", "道路驾驶", "模拟灯光");
        if (mentionsS2 && !mentionsS3) {
            return "SUBJECT2";
        }
        if (mentionsS3) {
            return "SUBJECT3";
        }
        if (mentionsS2) {
            return "SUBJECT2";
        }
        if (containsAny(lower, "环线", "主干道", "路口")) {
            return "SUBJECT3";
        }
        return "GENERAL";
    }

    private static void addIfContains(List<PitfallItem> target, String lowerText, String[] keywords, PitfallItem item) {
        if (target.size() >= 5) {
            return;
        }
        for (String kw : keywords) {
            if (lowerText.contains(kw)) {
                target.add(item);
                return;
            }
        }
    }

    private static void fillDistinctPitfalls(List<PitfallItem> target, List<PitfallItem> defaults, int desiredMin) {
        Set<String> titles = new LinkedHashSet<>();
        for (PitfallItem item : target) {
            titles.add(item.title());
        }
        for (PitfallItem candidate : defaults) {
            if (target.size() >= desiredMin) {
                break;
            }
            if (titles.add(candidate.title())) {
                target.add(candidate);
            }
        }
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeSeverity(String raw) {
        if (raw == null || raw.isBlank()) {
            return "MEDIUM";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if ("HIGH".equals(upper) || "MEDIUM".equals(upper) || "LOW".equals(upper)) {
            return upper;
        }
        return "MEDIUM";
    }

    private static String subjectCn(String hint) {
        return switch (hint) {
            case "SUBJECT2" -> "科目二（场地驾驶技能）";
            case "SUBJECT3" -> "科目三（道路驾驶技能）";
            default -> "实操考场通用";
        };
    }

    private static String extractText(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    private static String extractJsonObject(String text) {
        String s = text;
        if (s.startsWith("```")) {
            int firstNewline = s.indexOf('\n');
            if (firstNewline > 0) {
                s = s.substring(firstNewline + 1);
            }
            int fenceEnd = s.lastIndexOf("```");
            if (fenceEnd >= 0) {
                s = s.substring(0, fenceEnd);
            }
            s = s.trim();
        }
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return "";
        }
        return s.substring(start, end + 1);
    }

    private static String cleanAndClamp(@Nullable String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String clean = RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(raw))
                .replaceAll("[\\r\\n\\t]+", " ")
                .replaceAll(" {2,}", " ")
                .trim();
        return DocumentRagSnippetLookup.safeUtf16Truncate(clean, maxLen);
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private LocalDateTime nowLocal() {
        return LocalDateTime.ofInstant(clock.instant(), clock.getZone());
    }

    record RouteFactContext(
            Long routeId,
            @Nullable Long venueId,
            String venueName,
            String venueRegion,
            String venueAddress,
            String routeName,
            String routeDesc,
            boolean hasRoutePath,
            String subjectHint,
            String contentHash) {
    }
}
