package com.jiakao.ydt.ai.chatagent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.scope.ScopeUnavailableException;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityCollector;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.dto.AiReviewTrendVO;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.CoachInSchoolVO;
import com.jiakao.ydt.dto.CoachRankCardVO;
import com.jiakao.ydt.dto.ReviewPublicVO;
import com.jiakao.ydt.dto.SchoolPublicCardVO;
import com.jiakao.ydt.dto.SchoolPublicDetailVO;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizExamVenue;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizQuestionAction;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.service.ReviewQueryService;
import com.jiakao.ydt.service.ReviewTrendService;
import com.jiakao.ydt.service.SchoolQueryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure read-only domain data repository backing the 13 homepage chat agent tools.
 *
 * <p>All private queries derive identity strictly from {@link SecurityUser}; every serialized
 * payload is sanitized via {@link RoleAgentSensitiveDataPolicy} and length-bounded.</p>
 */
@Component
public class HomeChatReadRepository {

    public static final int DEFAULT_MAX_TOOL_CHARS = 1500;
    public static final int RAG_MAX_TOOL_CHARS = 2000;
    public static final int TREND_MAX_TOOL_CHARS = 2400;
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ObjectMapper objectMapper;
    private final SchoolQueryService schoolQueryService;
    private final SysCoachMapper coachMapper;
    private final ReviewQueryService reviewQueryService;
    private final AiRoleContextService roleContextService;
    private final WrongBookTool wrongBookTool;
    private final MockExamStatsTool mockExamStatsTool;
    private final StudentProgressContextTool studentProgressContextTool;
    private final StudentQuestionActionTool studentQuestionActionTool;
    private final QuestionQueryService questionQueryService;
    private final BizQuestionActionMapper questionActionMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final BizTrainingMapper trainingMapper;
    private final BizExamRegistrationMapper examRegistrationMapper;
    private final BizExamVenueMapper examVenueMapper;
    private final SysStudentMapper studentMapper;
    private final CoachStudentDetailCollector coachStudentDetailCollector;
    private final CoachStudentMonitorEngine coachStudentMonitorEngine;
    private final SchoolCoachQualityCollector schoolCoachQualityCollector;
    private final SchoolCoachMonitorEngine schoolCoachMonitorEngine;
    private final AgentScopeResolver agentScopeResolver;
    private final RoleAgentToolRegistry roleAgentToolRegistry;
    private final RagContextAssembler ragContextAssembler;
    private final ReviewTrendService reviewTrendService;

    public HomeChatReadRepository(
            ObjectMapper objectMapper,
            SchoolQueryService schoolQueryService,
            SysCoachMapper coachMapper,
            ReviewQueryService reviewQueryService,
            AiRoleContextService roleContextService,
            WrongBookTool wrongBookTool,
            MockExamStatsTool mockExamStatsTool,
            StudentProgressContextTool studentProgressContextTool,
            StudentQuestionActionTool studentQuestionActionTool,
            QuestionQueryService questionQueryService,
            BizQuestionActionMapper questionActionMapper,
            BizAppointmentMapper appointmentMapper,
            BizTrainingMapper trainingMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            BizExamVenueMapper examVenueMapper,
            SysStudentMapper studentMapper,
            CoachStudentDetailCollector coachStudentDetailCollector,
            CoachStudentMonitorEngine coachStudentMonitorEngine,
            SchoolCoachQualityCollector schoolCoachQualityCollector,
            SchoolCoachMonitorEngine schoolCoachMonitorEngine,
            AgentScopeResolver agentScopeResolver,
            RoleAgentToolRegistry roleAgentToolRegistry,
            RagContextAssembler ragContextAssembler) {
        this(objectMapper, schoolQueryService, coachMapper, reviewQueryService, roleContextService,
                wrongBookTool, mockExamStatsTool, studentProgressContextTool, studentQuestionActionTool,
                questionQueryService, questionActionMapper, appointmentMapper, trainingMapper,
                examRegistrationMapper, examVenueMapper, studentMapper, coachStudentDetailCollector,
                coachStudentMonitorEngine, schoolCoachQualityCollector, schoolCoachMonitorEngine,
                agentScopeResolver, roleAgentToolRegistry, ragContextAssembler, null);
    }

    @Autowired
    public HomeChatReadRepository(
            ObjectMapper objectMapper,
            SchoolQueryService schoolQueryService,
            SysCoachMapper coachMapper,
            ReviewQueryService reviewQueryService,
            AiRoleContextService roleContextService,
            WrongBookTool wrongBookTool,
            MockExamStatsTool mockExamStatsTool,
            StudentProgressContextTool studentProgressContextTool,
            StudentQuestionActionTool studentQuestionActionTool,
            QuestionQueryService questionQueryService,
            BizQuestionActionMapper questionActionMapper,
            BizAppointmentMapper appointmentMapper,
            BizTrainingMapper trainingMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            BizExamVenueMapper examVenueMapper,
            SysStudentMapper studentMapper,
            CoachStudentDetailCollector coachStudentDetailCollector,
            CoachStudentMonitorEngine coachStudentMonitorEngine,
            SchoolCoachQualityCollector schoolCoachQualityCollector,
            SchoolCoachMonitorEngine schoolCoachMonitorEngine,
            AgentScopeResolver agentScopeResolver,
            RoleAgentToolRegistry roleAgentToolRegistry,
            RagContextAssembler ragContextAssembler,
            ReviewTrendService reviewTrendService) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.schoolQueryService = schoolQueryService;
        this.coachMapper = coachMapper;
        this.reviewQueryService = reviewQueryService;
        this.roleContextService = roleContextService;
        this.wrongBookTool = wrongBookTool;
        this.mockExamStatsTool = mockExamStatsTool;
        this.studentProgressContextTool = studentProgressContextTool;
        this.studentQuestionActionTool = studentQuestionActionTool;
        this.questionQueryService = questionQueryService;
        this.questionActionMapper = questionActionMapper;
        this.appointmentMapper = appointmentMapper;
        this.trainingMapper = trainingMapper;
        this.examRegistrationMapper = examRegistrationMapper;
        this.examVenueMapper = examVenueMapper;
        this.studentMapper = studentMapper;
        this.coachStudentDetailCollector = coachStudentDetailCollector;
        this.coachStudentMonitorEngine = coachStudentMonitorEngine;
        this.schoolCoachQualityCollector = schoolCoachQualityCollector;
        this.schoolCoachMonitorEngine = schoolCoachMonitorEngine;
        this.agentScopeResolver = agentScopeResolver;
        this.roleAgentToolRegistry = roleAgentToolRegistry;
        this.ragContextAssembler = ragContextAssembler;
        this.reviewTrendService = reviewTrendService;
    }

    public ReadResult execute(
            String toolName,
            SecurityUser user,
            JsonNode args,
            LocalDateTime now,
            Integer subjectHint) {
        LocalDateTime effectiveNow = now == null ? LocalDateTime.now() : now;
        JsonNode safeArgs = args == null ? objectMapper.createObjectNode() : args;
        return switch (toolName) {
            case HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE -> searchDrivingKnowledge(safeArgs, subjectHint);
            case HomeChatToolCatalog.QUERY_PUBLIC_SCHOOLS -> queryPublicSchools(safeArgs);
            case HomeChatToolCatalog.QUERY_PUBLIC_COACHES_AND_REVIEWS -> queryPublicCoachesAndReviews(safeArgs, effectiveNow);
            case HomeChatToolCatalog.GET_MY_STUDENT_PROFILE -> queryStudentProfile(user);
            case HomeChatToolCatalog.GET_MY_WRONG_BOOK -> queryStudentWrongBook(user, safeArgs, subjectHint);
            case HomeChatToolCatalog.GET_MY_MOCK_EXAM_STATS -> queryStudentMockExamStats(user, safeArgs, subjectHint);
            case HomeChatToolCatalog.GET_MY_LEARNING_PROGRESS -> queryStudentLearningProgress(user, safeArgs, effectiveNow);
            case HomeChatToolCatalog.GET_MY_QUESTION_ACTIONS -> queryStudentQuestionActions(user, safeArgs, subjectHint);
            case HomeChatToolCatalog.GET_COACH_TEACHING_OVERVIEW -> queryCoachTeachingOverview(user, safeArgs, effectiveNow);
            case HomeChatToolCatalog.GET_COACH_SCHEDULE_AND_STUDENTS -> queryCoachScheduleAndStudents(user, safeArgs, effectiveNow);
            case HomeChatToolCatalog.GET_SCHOOL_OPERATIONS_OVERVIEW -> querySchoolOperationsOverview(user, safeArgs, effectiveNow);
            case HomeChatToolCatalog.GET_SCHOOL_COACH_QUALITY -> querySchoolCoachQuality(user, safeArgs, effectiveNow);
            case HomeChatToolCatalog.GET_ADMIN_PLATFORM_METRICS -> queryAdminPlatformMetrics(user, safeArgs, effectiveNow);
            default -> ReadResult.text(toSanitizedJson(Map.of("error", "不支持的只读工具"), DEFAULT_MAX_TOOL_CHARS));
        };
    }

    private ReadResult searchDrivingKnowledge(JsonNode args, Integer subjectHint) {
        String query = clampString(textArg(args, "query"), 120);
        if (query.isEmpty()) {
            return ReadResult.text(toSanitizedJson(Map.of("message", "未提供检索关键词"), DEFAULT_MAX_TOOL_CHARS));
        }
        Integer subject = theorySubjectArg(args, subjectHint);
        RagContextAssembler.RagContext ctx = ragContextAssembler.assembleForTool(query, subject);
        if (ctx.ragUnavailable()) {
            return new ReadResult(
                    toSanitizedJson(Map.of(
                            "ragUnavailable", true,
                            "message", "题库向量检索暂不可用，请基于通用驾考交规知识客观作答并说明未引用题库原文"), DEFAULT_MAX_TOOL_CHARS),
                    List.of(),
                    true);
        }
        if (!ctx.hasEvidence()) {
            return new ReadResult(
                    toSanitizedJson(Map.of("evidenceCount", 0, "message", "题库中未检索到直接匹配的条文"), DEFAULT_MAX_TOOL_CHARS),
                    List.of(),
                    false);
        }
        List<AiSource> sources = ctx.sources().size() > 5 ? ctx.sources().subList(0, 5) : ctx.sources();
        String sanitized = sanitizeAndClamp(ctx.promptText(), RAG_MAX_TOOL_CHARS);
        return new ReadResult(sanitized, sources, false);
    }

    private ReadResult queryPublicSchools(JsonNode args) {
        String city = clampString(textArg(args, "city"), 30);
        String keyword = clampString(textArg(args, "keyword"), 40);
        String sortBy = textArg(args, "sortBy");
        int limit = clampInt(intArg(args, "limit"), 1, 10, 5);

        List<SchoolPublicCardVO> rankings = safeList(schoolQueryService.publicRankings());
        List<SchoolPublicCardVO> allMatched = rankings.stream()
                .filter(Objects::nonNull)
                .filter(s -> city.isEmpty() || containsIgnoreCase(s.getCity(), city) || containsIgnoreCase(s.getName(), city))
                .filter(s -> keyword.isEmpty()
                        || containsIgnoreCase(s.getName(), keyword)
                        || containsIgnoreCase(s.getShortName(), keyword)
                        || containsIgnoreCase(s.getAddress(), keyword))
                .sorted(schoolComparator(sortBy))
                .toList();
        int totalMatched = allMatched.size();
        List<SchoolPublicCardVO> filtered = allMatched.stream()
                .limit(limit)
                .toList();

        List<Map<String, Object>> items = new ArrayList<>();
        for (SchoolPublicCardVO s : filtered) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", safeText(s.getName()));
            row.put("city", safeText(s.getCity()));
            row.put("address", clampString(safeText(s.getAddress()), 60));
            row.put("workHours", clampString(safeText(s.getWorkHours()), 40));
            row.put("priceC1", s.getPriceC1());
            row.put("priceC2", s.getPriceC2());
            row.put("ratingAvg", s.getRatingAvg());
            row.put("ratingCount", s.getRatingCount() == null ? 0L : s.getRatingCount());
            if (filtered.size() <= 2 && s.getId() != null) {
                try {
                    SchoolPublicDetailVO detail = schoolQueryService.publicDetail(s.getId());
                    if (detail != null && detail.getCoaches() != null && !detail.getCoaches().isEmpty()) {
                        List<String> coaches = detail.getCoaches().stream()
                                .filter(Objects::nonNull)
                                .limit(5)
                                .map(this::formatCoachSummary)
                                .toList();
                        row.put("coaches", coaches);
                    }
                } catch (RuntimeException ignored) {
                    // Best-effort coach overview enrichment; base ranking stays valid.
                }
            }
            items.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalMatched", totalMatched);
        out.put("returnedCount", items.size());
        out.put("schools", items);
        if (items.isEmpty()) {
            out.put("message", "当前未查到符合条件的在营驾校");
        }
        return ReadResult.withSchools(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS), filtered);
    }

    private ReadResult queryPublicCoachesAndReviews(JsonNode args, LocalDateTime now) {
        String schoolName = clampString(textArg(args, "schoolName"), 40);
        String coachName = clampString(textArg(args, "coachName"), 30);
        int limit = clampInt(intArg(args, "limit"), 1, 10, 5);
        boolean includeTrend = args.has("includeTrend")
                ? args.path("includeTrend").asBoolean(false)
                : args.has("days");
        boolean withTrend = includeTrend && reviewTrendService != null;
        int coachLimit = withTrend ? Math.min(limit, 5) : limit;
        int reviewLimit = withTrend ? Math.min(limit, 3) : Math.min(limit, 8);
        int reviewContentMax = withTrend ? 45 : 80;

        List<CoachRankCardVO> coaches = safeList(coachMapper.selectCoachPublicRankings()).stream()
                .filter(Objects::nonNull)
                .filter(c -> schoolName.isEmpty()
                        || containsIgnoreCase(c.getSchoolName(), schoolName)
                        || containsIgnoreCase(c.getSchoolShortName(), schoolName))
                .filter(c -> coachName.isEmpty() || containsIgnoreCase(c.getCoachName(), coachName))
                .limit(coachLimit)
                .toList();

        List<Map<String, Object>> coachItems = new ArrayList<>();
        for (CoachRankCardVO c : coaches) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("coachName", safeText(c.getCoachName()));
            row.put("schoolName", safeText(c.getSchoolName()));
            row.put("ratingAvg", c.getRatingAvg());
            row.put("ratingCount", c.getRatingCount() == null ? 0L : c.getRatingCount());
            coachItems.add(row);
        }

        List<ReviewPublicVO> reviews = safeList(reviewQueryService.recentPublic(30)).stream()
                .filter(Objects::nonNull)
                .filter(r -> schoolName.isEmpty() || containsIgnoreCase(r.getSchoolName(), schoolName))
                .filter(r -> coachName.isEmpty() || containsIgnoreCase(r.getCoachName(), coachName))
                .limit(reviewLimit)
                .toList();

        List<Map<String, Object>> reviewItems = new ArrayList<>();
        for (ReviewPublicVO r : reviews) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("schoolName", safeText(r.getSchoolName()));
            row.put("coachName", safeText(r.getCoachName()));
            row.put("schoolStars", r.getSchoolStars());
            row.put("coachStars", r.getCoachStars());
            row.put("reviewer", safeText(r.getReviewerLabel()));
            row.put("content", clampString(safeText(r.getContent()), reviewContentMax));
            reviewItems.add(row);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        if (withTrend) {
            int days = clampInt(intArg(args, "days"), 7, 365, 90);
            AiReviewTrendVO trend = reviewTrendService.buildPublicTrend(schoolName, coachName, days, now);
            out.put("reviewTrend", summarizeReviewTrend(trend));
            out.put("coaches", coachItems);
            out.put("recentReviews", reviewItems);
            return ReadResult.withChart(toSanitizedJson(out, TREND_MAX_TOOL_CHARS), trend);
        }
        out.put("coaches", coachItems);
        out.put("recentReviews", reviewItems);
        if (coachItems.isEmpty() && reviewItems.isEmpty()) {
            out.put("message", "当前未查到符合条件的公开教练或评价记录");
        }
        return ReadResult.text(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS));
    }

    private ReadResult queryStudentProfile(SecurityUser user) {
        AiRoleContextService.RoleContext ctx = roleContextService.resolveProfile(user);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("profileAvailable", ctx.privateDataAvailable());
        out.put("summary", ctx.content());
        if (ctx.studentSummary() != null) {
            AiRoleContextService.StudentProfileSummary s = ctx.studentSummary();
            out.put("learningStage", s.learningStage() == null
                    ? "未填写"
                    : CoachStudentDetailFacts.stageChineseLabel(s.learningStage()));
            out.put("enrolled", s.enrolled());
            if (s.enrollDate() != null) {
                out.put("enrollDate", s.enrollDate().toString());
            }
            if (!s.schoolName().isEmpty()) {
                out.put("schoolName", s.schoolName());
            }
            if (!s.coachName().isEmpty()) {
                out.put("coachName", s.coachName());
            }
        }
        return ReadResult.text(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS));
    }

    private ReadResult queryStudentWrongBook(SecurityUser user, JsonNode args, Integer subjectHint) {
        Integer explicitSubject = theorySubjectArg(args, subjectHint);
        String chapterFilter = clampString(textArg(args, "chapter"), 40);
        boolean onlyStubborn = args.path("onlyStubborn").asBoolean(false);
        int limit = clampInt(intArg(args, "limit"), 1, 10, 6);

        WrongBookTool.Result selected;
        Map<String, Object> dualSummary = null;
        if (explicitSubject != null) {
            selected = runWrongBook(user, explicitSubject);
        } else {
            WrongBookTool.Result s1 = runWrongBook(user, 1);
            WrongBookTool.Result s4 = runWrongBook(user, 4);
            dualSummary = Map.of("subject1Count", s1.questionCount(), "subject4Count", s4.questionCount());
            selected = s4.questionCount() > s1.questionCount() ? s4 : s1;
        }

        List<WrongBookTool.Item> filteredItems = selected.items().stream()
                .filter(i -> !onlyStubborn || i.wrongTimes() >= 2)
                .filter(i -> chapterFilter.isEmpty() || containsIgnoreCase(i.chapter(), chapterFilter))
                .limit(limit)
                .toList();

        Map<Long, BizQuestion> questions = filteredItems.isEmpty()
                ? Map.of()
                : questionQueryService.mapByIds(filteredItems.stream().map(WrongBookTool.Item::questionId).distinct().toList());

        List<Map<String, Object>> details = new ArrayList<>();
        for (WrongBookTool.Item item : filteredItems) {
            BizQuestion q = QuestionQueryService.questionById(questions, item.questionId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("questionId", item.questionId());
            row.put("chapter", safeText(item.chapter()));
            row.put("wrongTimes", item.wrongTimes());
            row.put("title", clampString(safeText(item.title()), 100));
            if (q != null) {
                row.put("answer", safeText(q.getAnswer()));
                row.put("analysis", clampString(safeText(q.getAnalysis()), 120));
            }
            details.add(row);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("subject", selected.subject() == 4 ? "科目四" : "科目一");
        if (dualSummary != null) {
            out.put("allSubjectsCount", dualSummary);
        }
        out.put("wrongQuestionCount", selected.questionCount());
        out.put("stubbornQuestionCount", selected.stubbornQuestionCount());
        out.put("topWeakChapters", topEntries(selected.chapterCounts(), 5));
        out.put("items", details);
        if (selected.questionCount() == 0) {
            out.put("message", "当前科目错题本暂无记录");
            return ReadResult.text(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS));
        }
        String topChapter = selected.chapterCounts().isEmpty()
                ? null
                : selected.chapterCounts().keySet().iterator().next();
        return ReadResult.withWeakDrillHint(
                toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS),
                new WeakDrillHint(selected.subject(), topChapter));
    }

    private ReadResult queryStudentMockExamStats(SecurityUser user, JsonNode args, Integer subjectHint) {
        Integer explicitSubject = theorySubjectArg(args, subjectHint);
        int days = clampInt(intArg(args, "days"), 7, 365, 90);

        MockExamStatsTool.Stats stats;
        Map<String, Object> otherSubjectCount = null;
        if (explicitSubject != null) {
            stats = runMockExamStats(user, explicitSubject, days);
        } else {
            MockExamStatsTool.Stats s1 = runMockExamStats(user, 1, days);
            MockExamStatsTool.Stats s4 = runMockExamStats(user, 4, days);
            otherSubjectCount = Map.of("subject1ExamCount", s1.examCount(), "subject4ExamCount", s4.examCount());
            stats = s4.examCount() > s1.examCount() ? s4 : s1;
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("subject", stats.subject() == 4 ? "科目四" : "科目一");
        out.put("windowDays", days);
        if (otherSubjectCount != null) {
            out.put("allSubjectsExamCount", otherSubjectCount);
        }
        out.put("examCount", stats.examCount());
        if (stats.hasHistory()) {
            out.put("averageScore", round2(stats.averageScore()));
            out.put("latestScore", stats.latestScore());
            out.put("highestScore", stats.highestScore());
            out.put("lowestScore", stats.lowestScore());
            out.put("passRatePct", round2(stats.passRate()));
            out.put("recentPassStreak", stats.recentPassStreak());
            out.put("trend", stats.trend());
            out.put("recentScores", stats.recentScores());
            out.put("weakChapters", stats.weakChapters().stream().limit(5).toList());
            if (!stats.weakChapters().isEmpty() || stats.latestScore() < 90) {
                String topWeakChapter = stats.weakChapters().isEmpty() ? null : stats.weakChapters().get(0);
                return ReadResult.withWeakDrillHint(
                        toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS),
                        new WeakDrillHint(stats.subject(), topWeakChapter));
            }
        } else {
            out.put("message", "近" + days + "天暂无模拟考试记录");
        }
        return ReadResult.text(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS));
    }

    private ReadResult queryStudentLearningProgress(SecurityUser user, JsonNode args, LocalDateTime now) {
        SysStudent student = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, user.getId()));
        if (student == null || student.getId() == null || !Objects.equals(student.getUserId(), user.getId())) {
            return ReadResult.text(toSanitizedJson(Map.of("message", "当前尚未创建学员档案或未报名驾校"), DEFAULT_MAX_TOOL_CHARS));
        }
        Integer subjectFilter = anySubjectArg(args);
        boolean includeHistory = args.path("includeHistory").asBoolean(false);
        Long studentId = student.getId();

        int toolSubject = Integer.valueOf(4).equals(subjectFilter) || Integer.valueOf(4).equals(student.getLearningStage()) ? 4 : 1;
        StudentProgressContextTool.Result progress = studentProgressContextTool.execute(
                new DrivingAgentToolContext(user, new DrivingAgentRequest(toolSubject, 90, null, 5), Map.of()));

        LambdaQueryWrapper<BizAppointment> apptWrapper = new LambdaQueryWrapper<BizAppointment>()
                .eq(BizAppointment::getStudentId, studentId);
        if (!includeHistory) {
            apptWrapper.ge(BizAppointment::getAppointmentTime, now.minusDays(1))
                    .orderByAsc(BizAppointment::getAppointmentTime);
        } else {
            apptWrapper.orderByDesc(BizAppointment::getAppointmentTime);
        }
        apptWrapper.last("LIMIT 50");
        List<Map<String, Object>> appointments = safeList(appointmentMapper.selectList(apptWrapper)).stream()
                .filter(Objects::nonNull)
                .filter(a -> Objects.equals(a.getStudentId(), studentId))
                .filter(a -> matchesSubjectFilter(a.getSubjectType(), subjectFilter))
                .limit(10)
                .map(a -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("subject", CoachStudentDetailFacts.subjectChineseLabel(a.getSubjectType()));
                    m.put("time", a.getAppointmentTime() == null ? "" : DT_FMT.format(a.getAppointmentTime()));
                    m.put("status", appointmentStatusLabel(a.getStatus()));
                    if (a.getRemark() != null && !a.getRemark().isBlank()) {
                        m.put("remark", clampString(a.getRemark(), 40));
                    }
                    return m;
                }).toList();

        List<Map<String, Object>> trainings = safeList(trainingMapper.selectList(
                new LambdaQueryWrapper<BizTraining>()
                        .eq(BizTraining::getStudentId, studentId)
                        .orderByDesc(BizTraining::getTrainingDate)
                        .orderByDesc(BizTraining::getId)
                        .last("LIMIT 50"))).stream()
                .filter(Objects::nonNull)
                .filter(t -> Objects.equals(t.getStudentId(), studentId))
                .filter(t -> matchesSubjectFilter(t.getSubjectType(), subjectFilter))
                .limit(10)
                .map(t -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("subject", CoachStudentDetailFacts.subjectChineseLabel(t.getSubjectType()));
                    m.put("date", t.getTrainingDate() == null ? "" : t.getTrainingDate().toString());
                    m.put("hours", t.getDurationHours());
                    m.put("score", t.getScore());
                    if (t.getContent() != null && !t.getContent().isBlank()) {
                        m.put("content", clampString(t.getContent(), 60));
                    }
                    return m;
                }).toList();

        List<BizExamRegistration> regs = safeList(examRegistrationMapper.selectList(
                new LambdaQueryWrapper<BizExamRegistration>()
                        .eq(BizExamRegistration::getStudentId, studentId)
                        .orderByDesc(BizExamRegistration::getExamDate)
                        .orderByDesc(BizExamRegistration::getId)
                        .last("LIMIT 50"))).stream()
                .filter(Objects::nonNull)
                .filter(r -> Objects.equals(r.getStudentId(), studentId))
                .filter(r -> matchesSubjectFilter(r.getExamSubject(), subjectFilter))
                .limit(10)
                .toList();

        Map<Long, String> venueNames = new HashMap<>();
        List<Map<String, Object>> examItems = new ArrayList<>();
        for (BizExamRegistration reg : regs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("subject", CoachStudentDetailFacts.subjectChineseLabel(reg.getExamSubject()));
            m.put("examDate", reg.getExamDate() == null ? "" : reg.getExamDate().toString());
            m.put("status", CoachStudentDetailFacts.examStatusChineseLabel(reg.getStatus()));
            if (reg.getExamScore() != null) {
                m.put("score", reg.getExamScore());
            }
            if (reg.getVenueId() != null && examVenueMapper != null) {
                String vName = venueNames.computeIfAbsent(reg.getVenueId(), id -> {
                    BizExamVenue venue = examVenueMapper.selectById(id);
                    return venue == null || venue.getName() == null ? "" : venue.getName().trim();
                });
                if (!vName.isEmpty()) {
                    m.put("venue", vName);
                }
            }
            examItems.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("learningStage", student.getLearningStage() == null
                ? "未填写" : CoachStudentDetailFacts.stageChineseLabel(student.getLearningStage()));
        out.put("passedSubjects", progress.passedSubjects());
        out.put("upcomingAppointmentCount", progress.upcomingAppointmentCount());
        out.put("recent30dTrainingCount", progress.recentTrainingCount());
        out.put("recent30dTrainingHours", progress.recentTrainingHours());
        out.put("appointments", appointments);
        out.put("recentTrainings", trainings);
        out.put("examRegistrations", examItems);
        return ReadResult.text(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS));
    }

    private ReadResult queryStudentQuestionActions(SecurityUser user, JsonNode args, Integer subjectHint) {
        Integer explicitSubject = theorySubjectArg(args, subjectHint);
        String type = textArg(args, "type");
        int limit = clampInt(intArg(args, "limit"), 1, 10, 6);

        StudentQuestionActionTool.Result summary;
        Map<String, Object> dualSummary = null;
        if (explicitSubject != null) {
            summary = studentQuestionActionTool.execute(
                    new DrivingAgentToolContext(user, new DrivingAgentRequest(explicitSubject, 365, null, 5), Map.of()));
        } else {
            StudentQuestionActionTool.Result s1 = studentQuestionActionTool.execute(
                    new DrivingAgentToolContext(user, new DrivingAgentRequest(1, 365, null, 5), Map.of()));
            StudentQuestionActionTool.Result s4 = studentQuestionActionTool.execute(
                    new DrivingAgentToolContext(user, new DrivingAgentRequest(4, 365, null, 5), Map.of()));
            int total1 = s1.favoriteCount() + s1.markedCount();
            int total4 = s4.favoriteCount() + s4.markedCount();
            dualSummary = Map.of("subject1Count", total1, "subject4Count", total4);
            summary = total4 > total1 ? s4 : s1;
        }
        int targetSubject = summary.subject();

        LambdaQueryWrapper<BizQuestionAction> q = new LambdaQueryWrapper<BizQuestionAction>()
                .eq(BizQuestionAction::getUserId, user.getId());
        if ("favorite".equalsIgnoreCase(type)) {
            q.eq(BizQuestionAction::getFavorite, true);
        } else if ("marked".equalsIgnoreCase(type)) {
            q.eq(BizQuestionAction::getMarked, true);
        } else {
            q.and(w -> w.eq(BizQuestionAction::getFavorite, true).or().eq(BizQuestionAction::getMarked, true));
        }
        q.orderByDesc(BizQuestionAction::getUpdateTime).last("LIMIT 100");

        List<BizQuestionAction> rows = safeList(questionActionMapper.selectList(q)).stream()
                .filter(Objects::nonNull)
                .filter(r -> Objects.equals(r.getUserId(), user.getId()))
                .filter(r -> r.getQuestionId() != null)
                .toList();
        Map<Long, BizQuestion> questions = rows.isEmpty()
                ? Map.of()
                : questionQueryService.mapByIds(rows.stream().map(BizQuestionAction::getQuestionId).distinct().toList());

        List<Map<String, Object>> items = new ArrayList<>();
        for (BizQuestionAction row : rows) {
            BizQuestion question = QuestionQueryService.questionById(questions, row.getQuestionId());
            if (question == null || !Objects.equals(question.getSubject(), targetSubject)) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("questionId", row.getQuestionId());
            m.put("chapter", safeText(ChapterNameNormalizer.normalize(question.getChapter())));
            m.put("favorite", Boolean.TRUE.equals(row.getFavorite()));
            m.put("marked", Boolean.TRUE.equals(row.getMarked()));
            m.put("title", clampString(safeText(question.getTitle()), 90));
            items.add(m);
            if (items.size() >= limit) {
                break;
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("subject", targetSubject == 4 ? "科目四" : "科目一");
        if (dualSummary != null) {
            out.put("allSubjectsCount", dualSummary);
        }
        out.put("favoriteCount", summary.favoriteCount());
        out.put("markedCount", summary.markedCount());
        out.put("favoriteChapters", topEntries(summary.favoriteChapterCounts(), 5));
        out.put("markedChapters", topEntries(summary.markedChapterCounts(), 5));
        out.put("items", items);
        return ReadResult.text(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS));
    }

    private ReadResult queryCoachTeachingOverview(SecurityUser user, JsonNode args, LocalDateTime now) {
        AgentScope scope;
        try {
            scope = agentScopeResolver.resolve(user);
        } catch (ScopeUnavailableException ex) {
            return ReadResult.text(toSanitizedJson(Map.of("message", ex.getMessage()), DEFAULT_MAX_TOOL_CHARS));
        }
        int days = clampInt(intArg(args, "days"), 7, 365, 30);
        String focus = textArg(args, "focus").toLowerCase(Locale.ROOT);

        RoleAgentAnalysisType analysisType = switch (focus) {
            case "readiness" -> RoleAgentAnalysisType.EXAM_READINESS;
            case "theory" -> RoleAgentAnalysisType.TEACHING_PLAN;
            default -> RoleAgentAnalysisType.STUDENT_RISK_REVIEW;
        };
        RoleAgentToolContext toolCtx = new RoleAgentToolContext(scope, analysisType, days, false, now);
        String toolName = switch (focus) {
            case "readiness" -> "COACH_READINESS";
            case "theory" -> "COACH_THEORY_WEAKNESS";
            default -> "COACH_FACTS";
        };
        RoleAgentFactBundle bundle = roleAgentToolRegistry.execute(toolName, toolCtx);

        CoachStudentDetailFacts.Snapshot snapshot = coachStudentDetailCollector.collectForCoach(
                scope.schoolId(), scope.coachId(), user.getId(), days, now);
        CoachStudentMonitorEngine.MonitorReport monitor = coachStudentMonitorEngine.evaluate(snapshot, analysisType, now.toLocalDate());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowDays", days);
        out.put("focus", focus.isEmpty() ? "overview" : focus);
        out.put("totalStudents", monitor.totalStudents());
        out.put("highRiskCount", monitor.highCount());
        out.put("mediumRiskCount", monitor.mediumCount());
        out.put("normalCount", monitor.normalCount());
        out.put("mockUnqualifiedCount", monitor.mockUnqualifiedCount());
        out.put("repeatExamBlockedCount", monitor.repeatExamBlockedCount());
        out.put("stalledCount", monitor.stalledCount());
        if (!bundle.theoryPractice().isEmpty()) {
            out.put("theoryStats", bundle.theoryPractice().stream().limit(12).map(tp -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("student", safeText(tp.displayName()));
                m.put("subject", Integer.valueOf(4).equals(tp.subject()) ? "科目四" : "科目一");
                m.put("attempts", tp.attempts());
                m.put("averageScore", tp.averageScore());
                m.put("latestScore", tp.latestScore());
                m.put("passRate", tp.passRate());
                m.put("wrongQuestions", tp.wrongBookQuestionCount());
                return m;
            }).toList());
        }
        if (!bundle.studentRisks().isEmpty()) {
            out.put("studentStatusSummary", bundle.studentRisks().stream().limit(12).map(sr -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("student", safeText(sr.displayName()));
                m.put("stage", sr.learningStage() == null ? "未填写"
                        : CoachStudentDetailFacts.stageChineseLabel(sr.learningStage()));
                m.put("latestMockScore", sr.latestMockScore());
                m.put("latestExamStatus", CoachStudentDetailFacts.examStatusChineseLabel(sr.latestExamStatus()));
                return m;
            }).toList());
        }
        if (!bundle.aggregates().isEmpty()) {
            out.put("aggregates", summarizeAggregates(bundle.aggregates(), 12));
        }
        if ("readiness".equals(focus)) {
            out.put("readyStudents", monitor.findings().stream()
                    .filter(f -> !f.isUnqualified())
                    .limit(10)
                    .map(this::summarizeCoachFinding)
                    .toList());
        }
        out.put("priorityStudents", monitor.findings().stream()
                .filter(CoachStudentMonitorEngine.StudentFinding::isUnqualified)
                .limit(10)
                .map(this::summarizeCoachFinding)
                .toList());
        return ReadResult.text(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS));
    }

    private ReadResult queryCoachScheduleAndStudents(SecurityUser user, JsonNode args, LocalDateTime now) {
        AgentScope scope;
        try {
            scope = agentScopeResolver.resolve(user);
        } catch (ScopeUnavailableException ex) {
            return ReadResult.text(toSanitizedJson(Map.of("message", ex.getMessage()), DEFAULT_MAX_TOOL_CHARS));
        }
        String keyword = clampString(textArg(args, "keyword"), 30);
        boolean onlyRisk = args.path("onlyRisk").asBoolean(false);
        int days = clampInt(intArg(args, "days"), 1, 30, 14);

        CoachStudentDetailFacts.Snapshot snapshot = coachStudentDetailCollector.collectForCoach(
                scope.schoolId(), scope.coachId(), user.getId(), days, now);
        CoachStudentMonitorEngine.MonitorReport report = coachStudentMonitorEngine.evaluate(
                snapshot, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, now.toLocalDate());

        Map<Long, String> studentNames = new HashMap<>();
        for (CoachStudentDetailFacts.StudentPortrait p : snapshot.students()) {
            if (p.studentId() != null) {
                studentNames.put(p.studentId(), p.displayName());
            }
        }

        List<Map<String, Object>> studentRows = report.findings().stream()
                .filter(f -> !onlyRisk || f.isUnqualified())
                .filter(f -> keyword.isEmpty() || containsIgnoreCase(f.student().displayName(), keyword))
                .limit(15)
                .map(this::summarizeCoachFinding)
                .toList();

        List<BizAppointment> appts = safeList(appointmentMapper.selectList(
                new LambdaQueryWrapper<BizAppointment>()
                        .eq(BizAppointment::getSchoolId, scope.schoolId())
                        .eq(BizAppointment::getCoachId, scope.coachId())
                        .ge(BizAppointment::getAppointmentTime, now.minusDays(1))
                        .le(BizAppointment::getAppointmentTime, now.plusDays(days))
                        .orderByAsc(BizAppointment::getAppointmentTime)
                        .last("LIMIT 15")));

        List<Map<String, Object>> apptRows = appts.stream()
                .filter(Objects::nonNull)
                .filter(a -> Objects.equals(a.getSchoolId(), scope.schoolId())
                        && Objects.equals(a.getCoachId(), scope.coachId()))
                .filter(a -> keyword.isEmpty()
                        || containsIgnoreCase(studentNames.getOrDefault(a.getStudentId(), ""), keyword))
                .limit(15)
                .map(a -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("student", studentNames.getOrDefault(a.getStudentId(), "学员"));
                    m.put("subject", CoachStudentDetailFacts.subjectChineseLabel(a.getSubjectType()));
                    m.put("time", a.getAppointmentTime() == null ? "" : DT_FMT.format(a.getAppointmentTime()));
                    m.put("status", appointmentStatusLabel(a.getStatus()));
                    if (a.getRemark() != null && !a.getRemark().isBlank()) {
                        m.put("remark", clampString(a.getRemark(), 40));
                    }
                    return m;
                }).toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("totalStudents", report.totalStudents());
        out.put("upcomingAppointments", apptRows);
        out.put("students", studentRows);
        return ReadResult.text(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS));
    }

    private ReadResult querySchoolOperationsOverview(SecurityUser user, JsonNode args, LocalDateTime now) {
        AgentScope scope;
        try {
            scope = agentScopeResolver.resolve(user);
        } catch (ScopeUnavailableException ex) {
            return ReadResult.text(toSanitizedJson(Map.of("message", ex.getMessage()), DEFAULT_MAX_TOOL_CHARS));
        }
        int days = clampInt(intArg(args, "days"), 7, 365, 30);
        String focus = textArg(args, "focus").toLowerCase(Locale.ROOT);

        RoleAgentAnalysisType analysisType = switch (focus) {
            case "load" -> RoleAgentAnalysisType.COACH_LOAD_REVIEW;
            case "funnel", "theory" -> RoleAgentAnalysisType.STUDENT_PROGRESS_RISK;
            default -> RoleAgentAnalysisType.OPERATIONS_PULSE;
        };
        String toolName = switch (focus) {
            case "funnel" -> "SCHOOL_ENROLLMENT_FUNNEL";
            case "theory" -> "SCHOOL_STUDENT_THEORY";
            case "load" -> "SCHOOL_COACH_LOAD";
            default -> "SCHOOL_FACTS";
        };
        RoleAgentFactBundle bundle = roleAgentToolRegistry.execute(
                toolName, new RoleAgentToolContext(scope, analysisType, days, false, now));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowDays", days);
        out.put("focus", focus.isEmpty() ? "overview" : focus);
        out.put("aggregates", summarizeAggregates(bundle.aggregates(), 15));
        if (!bundle.coachLoads().isEmpty()) {
            out.put("coachLoads", bundle.coachLoads().stream().limit(15).map(c -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("coach", safeText(c.displayName()));
                row.put("students", c.studentCount());
                row.put("upcomingAppointments", c.upcomingAppointmentCount());
                row.put("trainings", c.trainingCount());
                return row;
            }).toList());
        }
        if (!bundle.caveats().isEmpty()) {
            out.put("notes", bundle.caveats().stream().limit(4).toList());
        }
        return ReadResult.text(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS));
    }

    private ReadResult querySchoolCoachQuality(SecurityUser user, JsonNode args, LocalDateTime now) {
        AgentScope scope;
        try {
            scope = agentScopeResolver.resolve(user);
        } catch (ScopeUnavailableException ex) {
            return ReadResult.text(toSanitizedJson(Map.of("message", ex.getMessage()), DEFAULT_MAX_TOOL_CHARS));
        }
        String coachName = clampString(textArg(args, "coachName"), 30);
        boolean onlyAlert = args.path("onlyAlert").asBoolean(false);
        boolean withTrend = args.path("includeTrend").asBoolean(false) && reviewTrendService != null;
        int days = clampInt(intArg(args, "days"), 7, 365, 30);

        SchoolCoachQualityFacts.Snapshot snapshot = schoolCoachQualityCollector.collectForSchool(
                scope.schoolId(), days, now);
        SchoolCoachMonitorEngine.MonitorReport report = schoolCoachMonitorEngine.evaluate(
                snapshot, RoleAgentAnalysisType.OPERATIONS_PULSE);

        int coachLimit = withTrend ? 5 : 15;
        int reasonMax = withTrend ? 45 : 70;
        List<Map<String, Object>> coaches = report.findings().stream()
                .filter(f -> !onlyAlert || f.isUnqualified())
                .filter(f -> coachName.isEmpty() || containsIgnoreCase(f.coach().displayName(), coachName))
                .limit(coachLimit)
                .map(f -> {
                    SchoolCoachQualityFacts.CoachPortrait c = f.coach();
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("coach", c.displayName());
                    m.put("severity", severityChineseLabel(f.highestSeverity()));
                    m.put("stars", c.effectiveStars());
                    m.put("reviewCount", c.reviewCount());
                    m.put("activeStudents", c.activeStudentCount());
                    m.put("stalledStudents", c.stalledStudentCount());
                    m.put("repeatExamStudents", c.repeatExamStudentCount());
                    if (!f.combinedReason().isBlank()) {
                        m.put("reason", clampString(f.combinedReason(), reasonMax));
                    }
                    if (!withTrend && !c.recentLowStarSnippets().isEmpty()) {
                        m.put("lowStarSnippets", c.recentLowStarSnippets().stream().limit(2).toList());
                    }
                    return m;
                }).toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowDays", days);
        out.put("totalCoaches", report.totalCoaches());
        out.put("alertCoachCount", report.alertCoachCount());
        out.put("schoolAverageStars", report.schoolAverageStars());
        out.put("unassignedStudentCount", snapshot.unassignedStudentCount());
        if (withTrend) {
            AiReviewTrendVO trend = reviewTrendService.buildScopedTrend(
                    scope.schoolId(), "本校学员评价", coachName, days, now);
            out.put("reviewTrend", summarizeReviewTrend(trend));
            out.put("coaches", coaches);
            return ReadResult.withChart(toSanitizedJson(out, TREND_MAX_TOOL_CHARS), trend);
        }
        out.put("coaches", coaches);
        return ReadResult.text(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS));
    }

    private ReadResult queryAdminPlatformMetrics(SecurityUser user, JsonNode args, LocalDateTime now) {
        AgentScope scope;
        try {
            scope = agentScopeResolver.resolve(user);
        } catch (ScopeUnavailableException ex) {
            return ReadResult.text(toSanitizedJson(Map.of("message", ex.getMessage()), DEFAULT_MAX_TOOL_CHARS));
        }
        String focus = textArg(args, "focus").toLowerCase(Locale.ROOT);
        int defaultDays = "reviews".equals(focus) ? 90 : 30;
        int days = clampInt(intArg(args, "days"), 7, 365, defaultDays);

        if ("reviews".equals(focus) && reviewTrendService != null) {
            AiReviewTrendVO trend = reviewTrendService.buildScopedTrend(
                    null, "全平台学员评价", "", days, now);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("windowDays", days);
            out.put("focus", "reviews");
            out.put("reviewTrend", summarizeReviewTrend(trend));
            out.put("chartNote", "系统已在对话气泡内自动渲染可视化评价趋势图，请直接解读以上真实学员评价数据，切勿混淆报名审核状态");
            return ReadResult.withChart(toSanitizedJson(out, TREND_MAX_TOOL_CHARS), trend);
        }

        RoleAgentAnalysisType analysisType = switch (focus) {
            case "data_quality" -> RoleAgentAnalysisType.DATA_QUALITY_REVIEW;
            case "ai_governance" -> RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW;
            default -> RoleAgentAnalysisType.PLATFORM_PULSE;
        };
        String toolName = switch (focus) {
            case "onboarding" -> "ADMIN_ONBOARDING";
            case "enrollment" -> "ADMIN_ENROLLMENT";
            case "data_quality" -> "ADMIN_DATA_QUALITY";
            case "ai_governance" -> "ADMIN_AI_GOVERNANCE";
            default -> "ADMIN_FACTS";
        };
        RoleAgentFactBundle bundle = roleAgentToolRegistry.execute(
                toolName, new RoleAgentToolContext(scope, analysisType, days, false, now));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowDays", days);
        out.put("focus", focus.isEmpty() ? "overview" : focus);
        out.put("aggregates", summarizeAggregates(bundle.aggregates(), 20));
        if (!bundle.caveats().isEmpty()) {
            out.put("notes", bundle.caveats().stream().limit(5).toList());
        }
        return ReadResult.text(toSanitizedJson(out, DEFAULT_MAX_TOOL_CHARS));
    }

    private WrongBookTool.Result runWrongBook(SecurityUser user, int subject) {
        return wrongBookTool.execute(new DrivingAgentToolContext(
                user, new DrivingAgentRequest(subject, 365, null, 5), Map.of()));
    }

    private MockExamStatsTool.Stats runMockExamStats(SecurityUser user, int subject, int days) {
        return mockExamStatsTool.execute(new DrivingAgentToolContext(
                user, new DrivingAgentRequest(subject, days, null, 5), Map.of()));
    }

    private Map<String, Object> summarizeCoachFinding(CoachStudentMonitorEngine.StudentFinding f) {
        CoachStudentDetailFacts.StudentPortrait s = f.student();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", s.displayName());
        m.put("stage", s.stageLabel());
        m.put("risk", severityChineseLabel(f.highestSeverity()));
        if (s.subject1Mock().hasHistory()) {
            m.put("subject1MockLatest", s.subject1Mock().latestScore());
        }
        if (s.subject4Mock().hasHistory()) {
            m.put("subject4MockLatest", s.subject4Mock().latestScore());
        }
        if (s.upcomingExamDate() != null) {
            m.put("upcomingExam", CoachStudentDetailFacts.subjectChineseLabel(s.upcomingExamSubject())
                    + " " + s.upcomingExamDate());
        }
        if (!f.combinedReason().isBlank()) {
            m.put("reason", clampString(f.combinedReason(), 60));
        }
        return m;
    }

    private List<Map<String, Object>> summarizeAggregates(List<RoleAgentFactRows.AggregateRow> rows, int limit) {
        return safeList(rows).stream()
                .filter(Objects::nonNull)
                .limit(limit)
                .map(r -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("category", safeText(r.category()));
                    m.put("label", safeText(r.value()));
                    m.put("count", r.count());
                    return m;
                }).toList();
    }

    private String formatCoachSummary(CoachInSchoolVO coach) {
        String name = coach.getNickname() != null && !coach.getNickname().isBlank()
                ? coach.getNickname() : safeText(coach.getUsername());
        String spec = coach.getSpecialty() == null || coach.getSpecialty().isBlank()
                ? "" : "(" + coach.getSpecialty() + ")";
        String score = coach.getRatingAvg() == null ? "" : " " + coach.getRatingAvg() + "分";
        return name + spec + score;
    }

    private Comparator<SchoolPublicCardVO> schoolComparator(String sortBy) {
        if ("price_c1".equalsIgnoreCase(sortBy)) {
            return Comparator.comparing(SchoolPublicCardVO::getPriceC1,
                    Comparator.nullsLast(Comparator.naturalOrder()));
        }
        if ("price_c2".equalsIgnoreCase(sortBy)) {
            return Comparator.comparing(SchoolPublicCardVO::getPriceC2,
                    Comparator.nullsLast(Comparator.naturalOrder()));
        }
        return Comparator.comparing(SchoolPublicCardVO::getRatingAvg,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(SchoolPublicCardVO::getRatingCount,
                        Comparator.nullsLast(Comparator.reverseOrder()));
    }

    private Map<String, Integer> topEntries(Map<String, Integer> source, int limit) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        int count = 0;
        for (Map.Entry<String, Integer> entry : source.entrySet()) {
            if (count++ >= limit) {
                break;
            }
            out.put(entry.getKey(), entry.getValue());
        }
        return out;
    }

    private boolean matchesSubjectFilter(String rawSubject, Integer filter) {
        if (filter == null) {
            return true;
        }
        if (rawSubject == null || rawSubject.isBlank()) {
            return false;
        }
        String norm = rawSubject.trim().toUpperCase(Locale.ROOT);
        return norm.equals("SUBJECT" + filter)
                || norm.equals(String.valueOf(filter))
                || norm.equals(CoachStudentDetailFacts.subjectChineseLabel(String.valueOf(filter)));
    }

    private String appointmentStatusLabel(String status) {
        if (status == null) {
            return "未知";
        }
        return switch (status.trim().toUpperCase(Locale.ROOT)) {
            case "BOOKED" -> "已预约";
            case "CHECKED_IN" -> "已签到";
            case "COMPLETED" -> "已完成";
            case "CANCELLED" -> "已取消";
            case "NO_SHOW" -> "爽约";
            default -> status;
        };
    }

    private String severityChineseLabel(String severity) {
        if ("HIGH".equalsIgnoreCase(severity)) {
            return "高风险";
        }
        if ("MEDIUM".equalsIgnoreCase(severity)) {
            return "中风险";
        }
        return "正常";
    }

    private String toSanitizedJson(Object payload, int maxChars) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            return sanitizeAndClamp(json, maxChars);
        } catch (JsonProcessingException ex) {
            return "{\"error\":\"数据序列化失败\"}";
        }
    }

    static String sanitizeAndClamp(String text, int maxChars) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String sanitized = RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(text));
        if (sanitized.length() <= maxChars) {
            return sanitized;
        }
        int cut = Math.max(0, maxChars - 12);
        return sanitized.substring(0, cut) + "...(已截断)";
    }

    private static String textArg(JsonNode args, String field) {
        JsonNode node = args.path(field);
        return node.isMissingNode() || node.isNull() ? "" : node.asText("").trim();
    }

    private static Integer intArg(JsonNode args, String field) {
        JsonNode node = args.path(field);
        if (node.isIntegralNumber()) {
            return node.asInt();
        }
        if (node.isTextual()) {
            try {
                return Integer.parseInt(node.asText().trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Integer theorySubjectArg(JsonNode args, Integer fallbackHint) {
        Integer raw = intArg(args, "subject");
        if (Integer.valueOf(1).equals(raw) || Integer.valueOf(4).equals(raw)) {
            return raw;
        }
        if (Integer.valueOf(1).equals(fallbackHint) || Integer.valueOf(4).equals(fallbackHint)) {
            return fallbackHint;
        }
        return null;
    }

    private static Integer anySubjectArg(JsonNode args) {
        Integer raw = intArg(args, "subject");
        return (raw != null && raw >= 1 && raw <= 4) ? raw : null;
    }

    private static int clampInt(Integer val, int min, int max, int defaultVal) {
        if (val == null) {
            return defaultVal;
        }
        return Math.max(min, Math.min(max, val));
    }

    private static String clampString(String s, int maxLen) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        String clean = s.replaceAll("[\\r\\n\\t]+", " ").trim();
        return clean.length() <= maxLen ? clean : clean.substring(0, maxLen);
    }

    private static String safeText(String s) {
        return s == null ? "" : s.trim();
    }

    private static boolean containsIgnoreCase(String haystack, String needle) {
        if (haystack == null || needle == null || needle.isEmpty()) {
            return false;
        }
        return haystack.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }

    private static <T> List<T> safeList(List<T> rows) {
        return rows == null ? List.of() : rows;
    }

    private static double round2(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private Map<String, Object> summarizeReviewTrend(AiReviewTrendVO trend) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("title", trend.title());
        summary.put("scopeLabel", trend.scopeLabel());
        summary.put("windowDays", trend.windowDays());
        summary.put("totalReviews", trend.totalReviews());
        summary.put("avgSchoolStars", trend.avgSchoolStars());
        summary.put("avgCoachStars", trend.avgCoachStars());
        summary.put("positiveRatePct", trend.positiveRatePct());
        summary.put("lowStarCount", trend.lowStarCount());
        summary.put("chartAttached", true);
        if (trend.starDistribution() != null && !trend.starDistribution().isEmpty()) {
            summary.put("starDistribution", trend.starDistribution().stream().map(sb -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("stars", sb.stars());
                m.put("count", sb.count());
                m.put("ratioPct", sb.ratioPct());
                return m;
            }).toList());
        }
        summary.put("points", trend.points().stream().map(pt -> {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("period", pt.label());
            p.put("count", pt.reviewCount());
            if (pt.reviewCount() > 0) {
                p.put("schoolStars", pt.avgSchoolStars());
                p.put("coachStars", pt.avgCoachStars());
            }
            return p;
        }).toList());
        return summary;
    }

    public record WeakDrillHint(int subject, String chapter) {
    }

    public record ReadResult(
            String payload,
            List<AiSource> ragSources,
            boolean ragUnavailable,
            List<AiReviewTrendVO> charts,
            List<SchoolPublicCardVO> queriedSchools,
            WeakDrillHint weakDrillHint
    ) {
        public ReadResult {
            payload = payload == null ? "" : payload;
            ragSources = List.copyOf(ragSources == null ? List.of() : ragSources);
            charts = List.copyOf(charts == null ? List.of() : charts);
            queriedSchools = List.copyOf(queriedSchools == null ? List.of() : queriedSchools);
        }

        public ReadResult(String payload, List<AiSource> ragSources, boolean ragUnavailable) {
            this(payload, ragSources, ragUnavailable, List.of(), List.of(), null);
        }

        public ReadResult(
                String payload,
                List<AiSource> ragSources,
                boolean ragUnavailable,
                List<AiReviewTrendVO> charts) {
            this(payload, ragSources, ragUnavailable, charts, List.of(), null);
        }

        public static ReadResult text(String payload) {
            return new ReadResult(payload, List.of(), false, List.of(), List.of(), null);
        }

        public static ReadResult withChart(String payload, AiReviewTrendVO chart) {
            return new ReadResult(payload, List.of(), false,
                    chart == null ? List.of() : List.of(chart), List.of(), null);
        }

        public static ReadResult withSchools(String payload, List<SchoolPublicCardVO> schools) {
            return new ReadResult(payload, List.of(), false, List.of(),
                    schools == null ? List.of() : schools, null);
        }

        public static ReadResult withWeakDrillHint(String payload, WeakDrillHint hint) {
            return new ReadResult(payload, List.of(), false, List.of(), List.of(), hint);
        }
    }
}
