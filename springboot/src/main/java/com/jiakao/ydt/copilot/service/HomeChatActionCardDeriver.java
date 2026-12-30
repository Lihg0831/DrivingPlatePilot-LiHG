package com.jiakao.ydt.copilot.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer;
import com.jiakao.ydt.ai.chatagent.HomeChatReadRepository;
import com.jiakao.ydt.ai.chatagent.HomeChatToolCatalog;
import com.jiakao.ydt.ai.chatagent.HomeChatToolContext;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.copilot.config.CopilotActionProperties;
import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import com.jiakao.ydt.dto.SchoolPublicCardVO;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
import com.jiakao.ydt.reviewinsight.dto.ReviewInsightVO;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.AppointmentCommandService;
import com.jiakao.ydt.service.CoachScheduleService;
import com.jiakao.ydt.service.QuestionQueryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 0-LLM 确定性首页对话 Action Card 派生引擎（#4）。
 *
 * <p>严格基于服务端身份与只读工具侧信道，按需派生最多 2 张确认卡片：
 * {@code SCHOOL_COMPARE}（仅游客与未报名学员）、{@code APPOINTMENT_PREFILL}（仅已报名学员）、
 * {@code SMART_DRILL_LAUNCH}（仅已登录学员）。</p>
 */
@Service
public class HomeChatActionCardDeriver {

    private static final Logger log = LoggerFactory.getLogger(HomeChatActionCardDeriver.class);
    private static final int MAX_CARDS = 2;
    private static final int MAX_SCHOOLS = 3;
    private static final int MAX_COACHES = 20;
    private static final int MAX_SUMMARY_CHARS = 60;
    private static final int DEFAULT_DRILL_COUNT = 15;
    private static final int[] STANDARD_SLOTS_HOURS = {9, 14, 16, 10, 15, 18};
    private static final DateTimeFormatter CANONICAL_DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Pattern BUDGET_PREFIX_PATTERN = Pattern.compile(
            "(?:预算|不超过|低于|少于|控制在|<=|≤)\\s*(\\d{3,5})");
    private static final Pattern BUDGET_SUFFIX_PATTERN = Pattern.compile(
            "(\\d{3,5})\\s*(?:元|块)?\\s*(?:以内|以下|左右以内|封顶)");
    private static final Pattern C1_PATTERN = Pattern.compile("(?i)\\bC1\\b");
    private static final Pattern C2_PATTERN = Pattern.compile("(?i)\\bC2\\b");

    private static final Pattern BOOKING_CREATE_PATTERN = Pattern.compile(
            "(?:帮我|我想|我要|麻烦|可以|能否|安排|定一节|排一节).{0,10}(?:约车|练车|预约|约一下|约个|约一节)"
                    + "|(?:预约|约一下|约个|约一节|约车|约练).{0,10}(?:练车|教练|科二|科目二|科三|科目三|倒库|路考|场地|明天|后天|大后天|今天|周[一二三四五六日天]|星期[一二三四五六日天]|上午|下午|晚上)"
                    + "|(?:帮我约|我要约|我想约)");
    private static final Pattern BOOKING_QUERY_ONLY_PATTERN = Pattern.compile(
            "(?:查一下|查询|看看|查看|有哪些|有没有|还有哪些|我的预约|预约记录|预约状态|取消预约|怎么取消|改期|提前多久|多久|流程|怎么约|如何预约|怎么预约|注意事项|规则|条件|收费|多少钱)");
    private static final Pattern FORMAL_EXAM_ONLY_PATTERN = Pattern.compile(
            "(?:正式考试|约考|报考|考试预约|科一考试|科四考试|约科一|约科四)");

    private static final Pattern SUBJECT3_PATTERN = Pattern.compile("科三|科目三|路考|道路驾驶");
    private static final Pattern SUBJECT2_PATTERN = Pattern.compile("科二|科目二|倒库|倒车入库|坡道|侧方|曲线|直角");
    private static final Pattern SUBJECT4_PATTERN = Pattern.compile("科四|科目四|安全文明");
    private static final Pattern SUBJECT1_PATTERN = Pattern.compile("科一|科目一");

    private static final Pattern NEXT_WEEK_DAY_PATTERN = Pattern.compile("下(?:周|星期)([一二三四五六日天])");
    private static final Pattern THIS_WEEK_DAY_PATTERN = Pattern.compile("(?:这|本)?(?:周|星期)([一二三四五六日天])");
    private static final Pattern MONTH_DAY_PATTERN = Pattern.compile("(\\d{1,2})月(\\d{1,2})[日号]?");
    private static final Pattern EXPLICIT_HOUR_PATTERN = Pattern.compile("(下午|晚上|傍晚|上午|早上)?\\s*(\\d{1,2})\\s*(?:点|:|时)");

    private static final Pattern DRILL_INTENT_PATTERN = Pattern.compile(
            "刷题|特训|靶向|巩固|举一反三|练练|练习题|出.{0,4}题|做.{0,4}题|错题|薄弱|老错|总错|常错|手势|标志|标线|扣分|罚款");
    private static final Pattern DRILL_COUNT_PATTERN = Pattern.compile("(\\d{1,2})\\s*(?:道|个)?题");

    private final CopilotActionProperties properties;
    @Nullable
    private final SysStudentMapper studentMapper;
    @Nullable
    private final SysSchoolMapper schoolMapper;
    @Nullable
    private final SysCoachMapper coachMapper;
    @Nullable
    private final SysUserMapper userMapper;
    @Nullable
    private final BizAppointmentMapper appointmentMapper;
    @Nullable
    private final QuestionQueryService questionQueryService;
    @Nullable
    private final ReviewInsightService reviewInsightService;
    @Nullable
    private final CoachScheduleService coachScheduleService;

    @Autowired
    public HomeChatActionCardDeriver(
            CopilotActionProperties properties,
            SysStudentMapper studentMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            BizAppointmentMapper appointmentMapper,
            QuestionQueryService questionQueryService,
            ObjectProvider<ReviewInsightService> reviewInsightServiceProvider,
            ObjectProvider<CoachScheduleService> coachScheduleServiceProvider) {
        this(properties, studentMapper, schoolMapper, coachMapper, userMapper, appointmentMapper,
                questionQueryService,
                reviewInsightServiceProvider == null ? null : reviewInsightServiceProvider.getIfAvailable(),
                coachScheduleServiceProvider == null ? null : coachScheduleServiceProvider.getIfAvailable());
    }

    /** Backwards-compatible 8-arg constructor for existing unit tests. */
    public HomeChatActionCardDeriver(
            CopilotActionProperties properties,
            @Nullable SysStudentMapper studentMapper,
            @Nullable SysSchoolMapper schoolMapper,
            @Nullable SysCoachMapper coachMapper,
            @Nullable SysUserMapper userMapper,
            @Nullable BizAppointmentMapper appointmentMapper,
            @Nullable QuestionQueryService questionQueryService,
            @Nullable ReviewInsightService reviewInsightService) {
        this(properties, studentMapper, schoolMapper, coachMapper, userMapper, appointmentMapper,
                questionQueryService, reviewInsightService, null);
    }

    public HomeChatActionCardDeriver(
            CopilotActionProperties properties,
            @Nullable SysStudentMapper studentMapper,
            @Nullable SysSchoolMapper schoolMapper,
            @Nullable SysCoachMapper coachMapper,
            @Nullable SysUserMapper userMapper,
            @Nullable BizAppointmentMapper appointmentMapper,
            @Nullable QuestionQueryService questionQueryService,
            @Nullable ReviewInsightService reviewInsightService,
            @Nullable CoachScheduleService coachScheduleService) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.studentMapper = studentMapper;
        this.schoolMapper = schoolMapper;
        this.coachMapper = coachMapper;
        this.userMapper = userMapper;
        this.appointmentMapper = appointmentMapper;
        this.questionQueryService = questionQueryService;
        this.reviewInsightService = reviewInsightService;
        this.coachScheduleService = coachScheduleService;
    }

    public List<AiActionCardVO> derive(
            SecurityUser user,
            String userMessage,
            Integer subjectHint,
            HomeChatToolContext toolCtx) {
        if (!properties.isEnabled() || toolCtx == null) {
            return List.of();
        }
        String roleCode = HomeChatToolCatalog.resolveRoleCode(user);
        if (HomeChatToolCatalog.ROLE_UNKNOWN.equals(roleCode)) {
            return List.of();
        }

        String safeMessage = userMessage == null ? "" : userMessage.trim();
        SysStudent studentProfile = null;
        if (Roles.STUDENT.equals(roleCode) && user != null && user.getId() != null && studentMapper != null) {
            studentProfile = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, user.getId())
                    .last("LIMIT 1"));
        }

        List<AiActionCardVO> cards = new ArrayList<>(MAX_CARDS);

        // 1. SCHOOL_COMPARE (GUEST or unenrolled STUDENT only)
        boolean canCompareSchools = HomeChatToolCatalog.ROLE_GUEST.equals(roleCode)
                || (Roles.STUDENT.equals(roleCode) && (studentProfile == null || studentProfile.getSchoolId() == null));
        if (canCompareSchools && !toolCtx.queriedSchools().isEmpty()) {
            AiActionCardVO compareCard = deriveSchoolCompareCard(safeMessage, toolCtx.queriedSchools());
            if (compareCard != null) {
                cards.add(compareCard);
            }
        }

        // 2. APPOINTMENT_PREFILL (enrolled STUDENT only)
        if (cards.size() < MAX_CARDS
                && Roles.STUDENT.equals(roleCode)
                && studentProfile != null
                && studentProfile.getSchoolId() != null
                && matchesPracticeBookingIntent(safeMessage)) {
            AiActionCardVO apptCard = deriveAppointmentPrefillCard(studentProfile, safeMessage, toolCtx.now());
            if (apptCard != null) {
                cards.add(apptCard);
            }
        }

        // 3. SMART_DRILL_LAUNCH (logged-in STUDENT only)
        if (cards.size() < MAX_CARDS
                && Roles.STUDENT.equals(roleCode)
                && user != null
                && user.getId() != null) {
            AiActionCardVO drillCard = deriveSmartDrillCard(studentProfile, safeMessage, subjectHint, toolCtx.weakDrillHint());
            if (drillCard != null) {
                cards.add(drillCard);
            }
        }

        return cards.size() <= MAX_CARDS ? List.copyOf(cards) : List.copyOf(cards.subList(0, MAX_CARDS));
    }

    private AiActionCardVO deriveSchoolCompareCard(String message, List<SchoolPublicCardVO> queriedSchools) {
        List<SchoolPublicCardVO> valid = queriedSchools.stream()
                .filter(s -> s != null && s.getId() != null)
                .toList();
        if (valid.isEmpty()) {
            return null;
        }

        boolean wantC2 = C2_PATTERN.matcher(message).find();
        boolean wantC1 = C1_PATTERN.matcher(message).find();
        BigDecimal maxBudget = parseBudgetCeiling(message);

        List<SchoolPublicCardVO> filtered = valid;
        if (maxBudget != null || (wantC1 ^ wantC2)) {
            List<SchoolPublicCardVO> candidates = valid.stream()
                    .filter(s -> matchesBudgetAndLicense(s, maxBudget, wantC1, wantC2))
                    .toList();
            if (!candidates.isEmpty()) {
                filtered = candidates;
            }
        }

        List<SchoolPublicCardVO> top = filtered.stream().limit(MAX_SCHOOLS).toList();
        List<Long> schoolIds = top.stream().map(SchoolPublicCardVO::getId).toList();
        Map<Long, ReviewInsightVO> insights = fetchSchoolInsightsSafely(schoolIds);

        List<AiActionCardVO.SchoolOption> options = new ArrayList<>(top.size());
        for (SchoolPublicCardVO s : top) {
            ReviewInsightVO insight = insights.get(s.getId());
            List<String> pros = List.of();
            List<String> cons = List.of();
            String summary = "";
            if (insight != null && ReviewInsightVO.STATUS_READY.equals(insight.status())) {
                pros = insight.pros().stream().map(InsightTagVO::label).limit(2).toList();
                cons = insight.cons().stream().map(InsightTagVO::label).limit(2).toList();
                summary = clampText(insight.summaryText(), MAX_SUMMARY_CHARS);
            }
            options.add(new AiActionCardVO.SchoolOption(
                    s.getId(),
                    safeText(s.getName()),
                    safeText(s.getCity()),
                    s.getPriceC1(),
                    s.getPriceC2(),
                    s.getRatingAvg(),
                    s.getRatingCount() == null ? 0L : s.getRatingCount(),
                    pros,
                    cons,
                    summary));
        }
        return AiActionCardVO.schoolCompare(
                "为你整理了 " + options.size() + " 家在营驾校横向对比",
                "可直接预选报名驾校，或发起在线咨询了解班型详情",
                options);
    }

    private AiActionCardVO deriveAppointmentPrefillCard(
            SysStudent student,
            String message,
            LocalDateTime now) {
        if (schoolMapper == null || coachMapper == null || userMapper == null || appointmentMapper == null) {
            return null;
        }
        if (student.getWithdrawStatus() != null && !student.getWithdrawStatus().isBlank()) {
            return null;
        }
        SysSchool school = schoolMapper.selectById(student.getSchoolId());
        if (school == null || !Integer.valueOf(1).equals(school.getStatus())) {
            return null;
        }

        List<SysCoach> schoolCoaches = safeList(coachMapper.selectList(
                new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getSchoolId, student.getSchoolId())));
        if (schoolCoaches.isEmpty()) {
            return null;
        }

        Set<Long> coachUserIds = new LinkedHashSet<>();
        for (SysCoach c : schoolCoaches) {
            if (c != null && c.getUserId() != null) {
                coachUserIds.add(c.getUserId());
            }
        }
        Map<Long, SysUser> usersById = new HashMap<>();
        if (!coachUserIds.isEmpty()) {
            for (SysUser u : safeList(userMapper.selectBatchIds(coachUserIds))) {
                if (u != null && u.getId() != null) {
                    usersById.put(u.getId(), u);
                }
            }
        }

        List<ResolvedCoach> enabledCoaches = new ArrayList<>();
        for (SysCoach c : schoolCoaches) {
            if (c == null || c.getId() == null) {
                continue;
            }
            SysUser u = usersById.get(c.getUserId());
            if (u == null || !Integer.valueOf(1).equals(u.getStatus())) {
                continue;
            }
            String displayName = (u.getNickname() != null && !u.getNickname().isBlank())
                    ? u.getNickname().trim()
                    : safeText(u.getUsername());
            boolean isBound = Objects.equals(c.getId(), student.getCoachId());
            boolean mentioned = isCoachMentioned(message, displayName);
            enabledCoaches.add(new ResolvedCoach(c.getId(), displayName, isBound, mentioned));
        }
        if (enabledCoaches.isEmpty()) {
            return null;
        }

        // Mentioned coach first, then bound coach, then coachId ASC; cap at 20.
        enabledCoaches.sort(Comparator
                .comparing(ResolvedCoach::mentioned).reversed()
                .thenComparing(Comparator.comparing(ResolvedCoach::isBound).reversed())
                .thenComparing(ResolvedCoach::coachId));

        List<AiActionCardVO.CoachOption> coachOptions = enabledCoaches.stream()
                .limit(MAX_COACHES)
                .map(c -> new AiActionCardVO.CoachOption(c.coachId(), c.name(), c.isBound()))
                .toList();
        AiActionCardVO.CoachOption defaultCoach = coachOptions.get(0);

        String subjectType = resolvePracticeSubjectType(message, student.getLearningStage());
        LocalDateTime effectiveNow = now == null ? LocalDateTime.now() : now;
        LocalDateTime suggested = parseSuggestedDateTime(message, effectiveNow);

        List<BizAppointment> existing = safeList(appointmentMapper.selectList(
                new LambdaQueryWrapper<BizAppointment>()
                        .eq(BizAppointment::getSchoolId, student.getSchoolId())
                        .ge(BizAppointment::getAppointmentTime, effectiveNow)
                        .le(BizAppointment::getAppointmentTime, effectiveNow.plusDays(7))
                        .in(BizAppointment::getStatus, List.of("BOOKED", "CHECKED_IN"))
                        .and(w -> w.eq(BizAppointment::getCoachId, defaultCoach.coachId())
                                .or().eq(BizAppointment::getStudentId, student.getId()))));

        List<TimeInterval> busyIntervals = new ArrayList<>();
        List<LocalDateTime> relevantTimes = new ArrayList<>();
        for (BizAppointment appt : existing) {
            if (appt == null || appt.getAppointmentTime() == null) {
                continue;
            }
            String st = appt.getStatus() == null ? "" : appt.getStatus().trim().toUpperCase(Locale.ROOT);
            if (!"BOOKED".equals(st) && !"CHECKED_IN".equals(st)) {
                continue;
            }
            if (!Objects.equals(appt.getCoachId(), defaultCoach.coachId())
                    && !Objects.equals(appt.getStudentId(), student.getId())) {
                continue;
            }
            LocalDateTime end = CoachScheduleService.resolveAppointmentEnd(appt);
            busyIntervals.add(new TimeInterval(appt.getAppointmentTime(), end));
            relevantTimes.add(appt.getAppointmentTime());
        }

        LocalDateTime suggestedEnd = suggested.plusMinutes(CoachScheduleService.DEFAULT_DURATION_MINUTES);
        boolean overlapsAppointment = overlapsAny(suggested, suggestedEnd, busyIntervals);
        boolean blockedByLeaveOrSchedule = coachScheduleService != null
                && coachScheduleService.isIntervalBlockedByScheduleOrLeave(defaultCoach.coachId(), suggested, suggestedEnd);
        boolean hasConflict = overlapsAppointment || blockedByLeaveOrSchedule;
        String conflictReason = null;
        if (blockedByLeaveOrSchedule) {
            conflictReason = "该时段教练已请假或不在排班时间内，建议选择下方空闲时段（仅供参考，以提交校验为准）";
        } else if (overlapsAppointment) {
            conflictReason = "该时段已有预约冲突，建议选择下方空闲时段（仅供参考，以提交校验为准）";
        } else {
            for (LocalDateTime t : relevantTimes) {
                if (t.toLocalDate().equals(suggested.toLocalDate())
                        && Math.abs(Duration.between(t, suggested).toMinutes()) < 120) {
                    conflictReason = "该时段前后 2 小时内已有相邻预约，请注意衔接（仅供参考，以提交校验为准）";
                    break;
                }
            }
        }

        List<String> candidateSlots = buildCandidateSlots(
                suggested, effectiveNow, busyIntervals, defaultCoach.coachId(), coachScheduleService);

        return AiActionCardVO.appointmentPrefill(
                "练车预约确认卡",
                "核对教练、科目与时间后点击确认，直接写入系统预约",
                school.getId(),
                safeText(school.getName()),
                defaultCoach.coachId(),
                defaultCoach.name(),
                subjectType,
                CANONICAL_DT_FMT.format(suggested),
                hasConflict,
                conflictReason,
                candidateSlots,
                coachOptions,
                "首页 AI 助手快捷预约");
    }

    private AiActionCardVO deriveSmartDrillCard(
            @Nullable SysStudent student,
            String message,
            Integer subjectHint,
            @Nullable HomeChatReadRepository.WeakDrillHint weakHint) {
        boolean explicitIntent = matchesTheoryDrillIntent(message);
        if (weakHint == null && !explicitIntent) {
            return null;
        }
        // Avoid spawning a theory drill card on a pure practical booking prompt without a weak-chapter side-channel
        if (weakHint == null && matchesPracticeBookingIntent(message)) {
            return null;
        }

        int subject = resolveTheorySubject(message, weakHint, subjectHint, student);
        String allowlistedChapter = resolveAllowlistedChapter(subject, weakHint, message);
        int questionCount = parseQuestionCount(message);

        String title = allowlistedChapter != null
                ? allowlistedChapter + " · AI 靶向特训"
                : (subject == 4 ? "科目四" : "科目一") + " · AI 靶向特训";
        String subtitle = allowlistedChapter != null
                ? "已定位你的薄弱考点，跳转预填 " + questionCount + " 题举一反三特训"
                : "按你的错题与遗忘规律，跳转预填 " + questionCount + " 题综合靶向特训";

        return AiActionCardVO.smartDrillLaunch(
                title,
                subtitle,
                subject,
                "SMART_DRILL",
                allowlistedChapter,
                questionCount,
                "/app/mock-exam",
                "去开启 AI 靶向特训");
    }

    private String resolveAllowlistedChapter(
            int subject,
            @Nullable HomeChatReadRepository.WeakDrillHint weakHint,
            String message) {
        if (questionQueryService == null) {
            return null;
        }
        List<String> dbChapters = safeList(questionQueryService.chapters(subject));
        if (dbChapters.isEmpty()) {
            return null;
        }

        Map<String, String> normalizedToCanonical = new LinkedHashMap<>();
        for (String raw : dbChapters) {
            String norm = ChapterNameNormalizer.normalize(raw);
            if (norm != null) {
                normalizedToCanonical.putIfAbsent(norm, norm);
            }
        }
        if (normalizedToCanonical.isEmpty()) {
            return null;
        }

        if (weakHint != null && weakHint.chapter() != null && !weakHint.chapter().isBlank()) {
            String normalizedHint = ChapterNameNormalizer.normalize(weakHint.chapter());
            if (normalizedHint != null && normalizedToCanonical.containsKey(normalizedHint)) {
                return normalizedToCanonical.get(normalizedHint);
            }
        }

        if (message != null && !message.isBlank()) {
            for (String chapter : normalizedToCanonical.keySet()) {
                if (message.contains(chapter)) {
                    return chapter;
                }
            }
            // Also check common short keywords against normalized allowlist
            for (Map.Entry<String, String> alias : Map.of(
                    "手势", "交通信号",
                    "信号", "交通信号",
                    "标志", "交通标志",
                    "高速", "高速公路",
                    "交规", "道路交通安全法规",
                    "法规", "道路交通安全法规").entrySet()) {
                if (message.contains(alias.getKey())) {
                    for (String chapter : normalizedToCanonical.keySet()) {
                        if (chapter.contains(alias.getValue()) || alias.getValue().contains(chapter)) {
                            return chapter;
                        }
                    }
                }
            }
        }
        return null;
    }

    private Map<Long, ReviewInsightVO> fetchSchoolInsightsSafely(List<Long> schoolIds) {
        if (reviewInsightService == null || schoolIds == null || schoolIds.isEmpty()) {
            return Map.of();
        }
        try {
            Map<Long, ReviewInsightVO> map = reviewInsightService.getPublicBatch("SCHOOL", schoolIds);
            return map == null ? Map.of() : map;
        } catch (RuntimeException ex) {
            log.warn("copilot_school_insights_fetch_failed errorType={}", ex.getClass().getSimpleName());
            return Map.of();
        }
    }

    private static boolean matchesBudgetAndLicense(
            SchoolPublicCardVO school,
            BigDecimal maxBudget,
            boolean wantC1,
            boolean wantC2) {
        BigDecimal c1 = school.getPriceC1();
        BigDecimal c2 = school.getPriceC2();
        if (wantC2 && !wantC1) {
            if (c2 == null) return false;
            return maxBudget == null || c2.compareTo(maxBudget) <= 0;
        }
        if (wantC1 && !wantC2) {
            if (c1 == null) return false;
            return maxBudget == null || c1.compareTo(maxBudget) <= 0;
        }
        if (maxBudget == null) {
            return true;
        }
        boolean c1Ok = c1 != null && c1.compareTo(maxBudget) <= 0;
        boolean c2Ok = c2 != null && c2.compareTo(maxBudget) <= 0;
        return c1Ok || c2Ok;
    }

    private static BigDecimal parseBudgetCeiling(String message) {
        if (message == null || message.isBlank()) {
            return null;
        }
        Matcher m1 = BUDGET_PREFIX_PATTERN.matcher(message);
        if (m1.find()) {
            return new BigDecimal(m1.group(1));
        }
        Matcher m2 = BUDGET_SUFFIX_PATTERN.matcher(message);
        if (m2.find()) {
            return new BigDecimal(m2.group(1));
        }
        return null;
    }

    private static boolean matchesPracticeBookingIntent(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        boolean hasBookingVerb = BOOKING_CREATE_PATTERN.matcher(message).find();
        if (!hasBookingVerb) {
            return false;
        }
        boolean isFormalExam = FORMAL_EXAM_ONLY_PATTERN.matcher(message).find()
                && !message.contains("练车")
                && !message.contains("约车")
                && !SUBJECT2_PATTERN.matcher(message).find()
                && !SUBJECT3_PATTERN.matcher(message).find();
        if (isFormalExam) {
            return false;
        }
        if (BOOKING_QUERY_ONLY_PATTERN.matcher(message).find()
                && !message.contains("帮我约")
                && !message.contains("我要约")
                && !message.contains("我想约")
                && !message.contains("约一下")
                && !message.contains("约个")
                && !message.contains("约一节")) {
            return false;
        }
        return true;
    }

    private static boolean matchesTheoryDrillIntent(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        boolean hasDrillCue = DRILL_INTENT_PATTERN.matcher(message).find();
        if (!hasDrillCue) {
            return false;
        }
        boolean purelyPractical = (SUBJECT2_PATTERN.matcher(message).find() || SUBJECT3_PATTERN.matcher(message).find())
                && !SUBJECT1_PATTERN.matcher(message).find()
                && !SUBJECT4_PATTERN.matcher(message).find()
                && !message.contains("刷题")
                && !message.contains("错题")
                && !message.contains("特训");
        return !purelyPractical;
    }

    private static String resolvePracticeSubjectType(String message, Integer learningStage) {
        if (SUBJECT3_PATTERN.matcher(message).find()) {
            return "SUBJECT3";
        }
        if (SUBJECT2_PATTERN.matcher(message).find()) {
            return "SUBJECT2";
        }
        return Integer.valueOf(3).equals(learningStage) ? "SUBJECT3" : "SUBJECT2";
    }

    private static int resolveTheorySubject(
            String message,
            @Nullable HomeChatReadRepository.WeakDrillHint weakHint,
            Integer subjectHint,
            @Nullable SysStudent student) {
        if (SUBJECT4_PATTERN.matcher(message).find()) {
            return 4;
        }
        if (SUBJECT1_PATTERN.matcher(message).find()) {
            return 1;
        }
        if (weakHint != null && (weakHint.subject() == 1 || weakHint.subject() == 4)) {
            return weakHint.subject();
        }
        if (Integer.valueOf(4).equals(subjectHint)) {
            return 4;
        }
        if (Integer.valueOf(1).equals(subjectHint)) {
            return 1;
        }
        return (student != null && Integer.valueOf(4).equals(student.getLearningStage())) ? 4 : 1;
    }

    private static int parseQuestionCount(String message) {
        if (message != null) {
            Matcher m = DRILL_COUNT_PATTERN.matcher(message);
            if (m.find()) {
                try {
                    int parsed = Integer.parseInt(m.group(1));
                    return Math.max(10, Math.min(20, parsed));
                } catch (NumberFormatException ignored) {
                    // fall through to default
                }
            }
        }
        return DEFAULT_DRILL_COUNT;
    }

    private static boolean isCoachMentioned(String message, String coachName) {
        if (message == null || message.isBlank() || coachName == null || coachName.isBlank()) {
            return false;
        }
        if (message.contains(coachName)) {
            return true;
        }
        String surname = coachName.substring(0, 1);
        return message.contains(surname + "教练");
    }

    private static LocalDateTime parseSuggestedDateTime(String message, LocalDateTime now) {
        LocalDate baseDate = now.toLocalDate();
        LocalDate targetDate = null;

        if (message.contains("今天") || message.contains("今日")) {
            targetDate = baseDate;
        } else if (message.contains("明天") || message.contains("明日")) {
            targetDate = baseDate.plusDays(1);
        } else if (message.contains("大后天")) {
            targetDate = baseDate.plusDays(3);
        } else if (message.contains("后天")) {
            targetDate = baseDate.plusDays(2);
        } else {
            Matcher nextWeek = NEXT_WEEK_DAY_PATTERN.matcher(message);
            Matcher thisWeek = THIS_WEEK_DAY_PATTERN.matcher(message);
            Matcher monthDay = MONTH_DAY_PATTERN.matcher(message);
            if (nextWeek.find()) {
                DayOfWeek dow = parseChineseDayOfWeek(nextWeek.group(1));
                LocalDate nextMonday = baseDate.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
                targetDate = nextMonday.plusDays(dow.getValue() - 1L);
            } else if (thisWeek.find()) {
                DayOfWeek dow = parseChineseDayOfWeek(thisWeek.group(1));
                targetDate = baseDate.with(TemporalAdjusters.nextOrSame(dow));
            } else if (monthDay.find()) {
                try {
                    int month = Integer.parseInt(monthDay.group(1));
                    int day = Integer.parseInt(monthDay.group(2));
                    LocalDate candidate = LocalDate.of(baseDate.getYear(), month, day);
                    if (candidate.isBefore(baseDate)) {
                        candidate = candidate.plusYears(1);
                    }
                    targetDate = candidate;
                } catch (RuntimeException ignored) {
                    targetDate = null;
                }
            }
        }
        if (targetDate == null) {
            targetDate = baseDate.plusDays(1);
        }

        int hour = 9;
        Matcher hourMatcher = EXPLICIT_HOUR_PATTERN.matcher(message);
        if (hourMatcher.find()) {
            String period = hourMatcher.group(1);
            int rawHour = Integer.parseInt(hourMatcher.group(2));
            boolean explicitAfternoon = period != null && (period.contains("下午") || period.contains("晚") || period.contains("傍晚"));
            boolean sentenceAfternoon = period == null
                    && (message.contains("下午") || message.contains("晚上") || message.contains("傍晚"))
                    && !message.contains("上午")
                    && !message.contains("早上");
            if ((explicitAfternoon || sentenceAfternoon) && rawHour >= 1 && rawHour <= 11) {
                rawHour += 12;
            }
            hour = Math.max(7, Math.min(21, rawHour));
        } else if (message.contains("下午")) {
            hour = 14;
        } else if (message.contains("晚上") || message.contains("傍晚")) {
            hour = 18;
        } else if (message.contains("中午")) {
            hour = 12;
        } else if (message.contains("上午") || message.contains("早上")) {
            hour = 9;
        }

        LocalDateTime suggested = targetDate.atTime(hour, 0, 0);
        if (!suggested.isAfter(now)) {
            suggested = now.toLocalDate().plusDays(1).atTime(hour, 0, 0);
        }
        return suggested;
    }

    private static DayOfWeek parseChineseDayOfWeek(String ch) {
        return switch (ch) {
            case "一" -> DayOfWeek.MONDAY;
            case "二" -> DayOfWeek.TUESDAY;
            case "三" -> DayOfWeek.WEDNESDAY;
            case "四" -> DayOfWeek.THURSDAY;
            case "五" -> DayOfWeek.FRIDAY;
            case "六" -> DayOfWeek.SATURDAY;
            default -> DayOfWeek.SUNDAY;
        };
    }

    private static boolean overlapsAny(LocalDateTime start, LocalDateTime end, List<TimeInterval> intervals) {
        for (TimeInterval iv : intervals) {
            if (AppointmentCommandService.intervalsOverlap(start, end, iv.start(), iv.end())) {
                return true;
            }
        }
        return false;
    }

    private static List<String> buildCandidateSlots(
            LocalDateTime suggested,
            LocalDateTime now,
            List<TimeInterval> busyIntervals,
            Long coachId,
            @Nullable CoachScheduleService scheduleService) {
        Set<String> slots = new LinkedHashSet<>();
        LocalDateTime suggestedEnd = suggested.plusMinutes(CoachScheduleService.DEFAULT_DURATION_MINUTES);
        if (suggested.isAfter(now)
                && !overlapsAny(suggested, suggestedEnd, busyIntervals)
                && (scheduleService == null || !scheduleService.isIntervalBlockedByScheduleOrLeave(coachId, suggested, suggestedEnd))) {
            slots.add(CANONICAL_DT_FMT.format(suggested));
        }
        LocalDate startDay = suggested.toLocalDate();
        for (int dayOffset = 0; dayOffset <= 7 && slots.size() < 3; dayOffset++) {
            LocalDate d = startDay.plusDays(dayOffset);
            for (int h : STANDARD_SLOTS_HOURS) {
                LocalDateTime candidate = d.atTime(h, 0, 0);
                LocalDateTime candidateEnd = candidate.plusMinutes(CoachScheduleService.DEFAULT_DURATION_MINUTES);
                if (candidate.isAfter(now)
                        && !overlapsAny(candidate, candidateEnd, busyIntervals)
                        && (scheduleService == null || !scheduleService.isIntervalBlockedByScheduleOrLeave(coachId, candidate, candidateEnd))) {
                    slots.add(CANONICAL_DT_FMT.format(candidate));
                    if (slots.size() >= 3) {
                        break;
                    }
                }
            }
        }
        return List.copyOf(slots);
    }

    private record TimeInterval(LocalDateTime start, LocalDateTime end) {
    }

    private static String clampText(String s, int maxLen) {
        if (s == null || s.isBlank()) {
            return "";
        }
        String trimmed = s.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String safeText(String s) {
        return s == null ? "" : s.trim();
    }

    private static <T> List<T> safeList(List<T> rows) {
        return rows == null ? List.of() : rows;
    }

    private record ResolvedCoach(Long coachId, String name, boolean isBound, boolean mentioned) {
    }
}
