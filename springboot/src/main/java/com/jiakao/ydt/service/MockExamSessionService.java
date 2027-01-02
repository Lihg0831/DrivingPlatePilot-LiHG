package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.MockQuestionActionRequest;
import com.jiakao.ydt.dto.MockQuestionActionVO;
import com.jiakao.ydt.dto.MockStartRequest;
import com.jiakao.ydt.dto.MockStartResponse;
import com.jiakao.ydt.dto.QuestionExamVO;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizMockExamSession;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizQuestionAction;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.examai.dto.SmartDrillPlanVO;
import com.jiakao.ydt.examai.service.SmartDrillAssembler;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.MockExamService.SubmittedGuestSession;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.jiakao.ydt.service.MockExamHistoryHydrator.FORBIDDEN_PREFIX;
import static com.jiakao.ydt.service.MockExamHistoryHydrator.requireMockSubject;

/**
 * 模拟考试会话管理、题库抽题装配、动作标记与防作弊边界校验服务。
 */
@Service
public class MockExamSessionService {

    static final long SESSION_TTL_MINUTES = 45;
    static final String SESSION_ACTIVE = "ACTIVE";
    static final String SESSION_EXPIRED = "EXPIRED";
    static final String SESSION_SUBMITTED = "SUBMITTED";
    static final String MODE_SMART_DRILL = "SMART_DRILL";

    static final String WRONG_BOOK_EMPTY_MESSAGE = "EXAM_WRONG_BOOK_EMPTY: 当前科目暂无可用错题";
    static final String QUESTION_COUNT_INVALID_MESSAGE = "EXAM_QUESTION_COUNT_INVALID: 题库题目数量不足，无法开始模拟考试";
    static final String MODE_INVALID_PREFIX = "EXAM_MODE_INVALID: ";
    static final String SESSION_NOT_FOUND_PREFIX = "EXAM_SESSION_NOT_FOUND: ";
    static final String SUBJECT_MISMATCH_PREFIX = "EXAM_SUBJECT_MISMATCH: ";
    static final String STATE_INVALID_PREFIX = "EXAM_STATE_INVALID: ";
    static final String QUESTION_NOT_IN_SESSION_PREFIX = "EXAM_QUESTION_NOT_IN_SESSION: ";
    static final String QUESTION_NOT_FOUND_PREFIX = "EXAM_QUESTION_NOT_FOUND: ";
    static final String SESSION_INVALID_PREFIX = "EXAM_SESSION_INVALID: ";
    static final String ANSWER_INVALID_PREFIX = "EXAM_ANSWER_INVALID: ";
    static final String ACTION_SAVE_FAILED_PREFIX = "EXAM_ACTION_SAVE_FAILED: ";
    static final String PERSIST_FAILED_PREFIX = "EXAM_PERSIST_FAILED: ";

    private static final int MAX_GUEST_SESSION_COUNT = 4096;
    private static final long GUEST_SESSION_RETENTION_MINUTES = 5;
    private static final long GUEST_SUBMITTED_RETENTION_MINUTES = 30;
    private static final SecureRandom SESSION_RANDOM = new SecureRandom();

    private final QuestionQueryService questionQueryService;
    private final BizWrongBookMapper wrongBookMapper;
    private final BizMockExamSessionMapper sessionMapper;
    private final ObjectMapper objectMapper;
    private final BizQuestionActionMapper actionMapper;
    private final SmartDrillAssembler smartDrillAssembler;
    private final MockExamHistoryHydrator historyHydrator;
    private final Clock clock;
    private final GuestSessionStore guestSessionStore = new GuestSessionStore();

    @Autowired
    public MockExamSessionService(
            QuestionQueryService questionQueryService, BizWrongBookMapper wrongBookMapper,
            BizMockExamSessionMapper sessionMapper, ObjectMapper objectMapper,
            BizQuestionActionMapper actionMapper, ObjectProvider<SmartDrillAssembler> smartDrillAssemblerProvider,
            MockExamHistoryHydrator historyHydrator) {
        this(questionQueryService, wrongBookMapper, sessionMapper, objectMapper, actionMapper,
                smartDrillAssemblerProvider == null ? null : smartDrillAssemblerProvider.getIfAvailable(),
                historyHydrator, Clock.systemDefaultZone());
    }

    public MockExamSessionService(
            QuestionQueryService questionQueryService, BizWrongBookMapper wrongBookMapper,
            BizMockExamSessionMapper sessionMapper, ObjectMapper objectMapper,
            BizQuestionActionMapper actionMapper, SmartDrillAssembler smartDrillAssembler,
            MockExamHistoryHydrator historyHydrator, Clock clock) {
        this.questionQueryService = questionQueryService;
        this.wrongBookMapper = wrongBookMapper;
        this.sessionMapper = sessionMapper;
        this.objectMapper = objectMapper;
        this.actionMapper = actionMapper;
        this.smartDrillAssembler = smartDrillAssembler;
        this.historyHydrator = historyHydrator;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    @Transactional(rollbackFor = Exception.class)
    public MockStartResponse start(Long userId, MockStartRequest req) {
        validateStartRequest(req);
        String mode = normalizeMode(req.getMode());
        String normLicense = QuestionQueryService.normalizeLicenseTypeFilter(req.getLicenseType());
        String normRegion = QuestionQueryService.normalizeRegionCodeFilter(req.getRegionCode());
        String normTopic = QuestionQueryService.normalizeSpecialTopicFilter(req.getSpecialTopic());
        if (req.isWrongBook() && "SIMULATION".equals(mode)) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "错题本练习不支持实战模拟");
        }
        if (req.isWrongBook() && MODE_SMART_DRILL.equals(mode)) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "AI 靶向特训与错题本练习不能同时开启");
        }
        if (userId == null && MODE_SMART_DRILL.equals(mode)
                && (req.getSeedQuestionIds() == null || req.getSeedQuestionIds().isEmpty())) {
            throw new BusinessException(400, FORBIDDEN_PREFIX + "游客模式仅支持基于本场错题的变体巩固");
        }
        List<BizQuestion> list = questionsForStart(userId, req, mode, normLicense, normRegion, normTopic);
        if (list.isEmpty()) {
            if (req.isWrongBook()) throw new BusinessException(400, WRONG_BOOK_EMPTY_MESSAGE);
            String subjectLabel = Integer.valueOf(1).equals(req.getSubject()) ? "科目一" : "科目四";
            throw new BusinessException(400, "EXAM_QUESTION_POOL_EMPTY: " + subjectLabel + "题库暂无可用题目");
        }
        List<QuestionExamVO> examVos;
        SmartDrillPlanVO drillPlan = null;
        if (MODE_SMART_DRILL.equals(mode)) {
            if (smartDrillAssembler != null) {
                SmartDrillAssembler.SmartDrillSelection sel = smartDrillAssembler.assemble(userId, req, list, userId != null);
                examVos = sel.items();
                drillPlan = sel.plan();
            } else {
                int smartLimit = Math.min(SmartDrillAssembler.MAX_SMART_DRILL_COUNT,
                        req.getQuestionCount() == null ? SmartDrillAssembler.DEFAULT_SMART_DRILL_COUNT : req.getQuestionCount());
                Collections.shuffle(list);
                examVos = list.stream().limit(Math.min(smartLimit, list.size())).map(this::toExamVo).toList();
            }
        } else {
            examVos = selectStandardModeQuestions(req, mode, list);
        }
        if (examVos.isEmpty()) throw new BusinessException(400, QUESTION_COUNT_INVALID_MESSAGE);
        List<Long> questionIds = examVos.stream().map(QuestionExamVO::getId).toList();
        if (questionIds.stream().anyMatch(Objects::isNull)) throw new BusinessException(400, SESSION_INVALID_PREFIX + "题库存在无效题目编号");
        LocalDateTime startedAt = LocalDateTime.now(clock), expiresAt = startedAt.plusMinutes(SESSION_TTL_MINUTES);
        String rawToken = newSessionToken();
        BizMockExamSession session = buildSessionEntity(userId, req.getSubject(), mode, questionIds, startedAt, expiresAt, rawToken);
        if (userId == null) {
            guestSessionStore.put(session, startedAt);
        } else {
            int inserted = wrapPersist("考试会话创建失败", () -> sessionMapper.insert(session));
            if (inserted != 1 || session.getId() == null) throw new BusinessException(400, PERSIST_FAILED_PREFIX + "考试会话创建失败");
        }
        return new MockStartResponse(rawToken, expiresAt, examVos, loadUserQuestionActions(userId, questionIds), drillPlan);
    }

    private List<QuestionExamVO> selectStandardModeQuestions(MockStartRequest req, String mode, List<BizQuestion> list) {
        int n;
        if ("SIMULATION".equals(mode)) {
            n = requiredSimulationCount(req.getSubject());
            if (list.size() < n) throw new BusinessException(400, QUESTION_COUNT_INVALID_MESSAGE);
            Collections.shuffle(list);
        } else if ("SEQUENTIAL".equals(mode)) {
            int startNo = req.getStartQuestionNo() == null ? 1 : req.getStartQuestionNo();
            if (startNo > list.size()) throw new BusinessException(400, QUESTION_COUNT_INVALID_MESSAGE);
            list = new ArrayList<>(list.subList(startNo - 1, list.size()));
            n = Math.min(requestedQuestionCount(req), list.size());
        } else {
            Collections.shuffle(list);
            n = Math.min(requestedQuestionCount(req), list.size());
        }
        return list.stream().limit(n).map(this::toExamVo).collect(Collectors.toList());
    }

    private BizMockExamSession buildSessionEntity(
            Long userId, Integer subject, String mode, List<Long> questionIds,
            LocalDateTime startedAt, LocalDateTime expiresAt, String rawToken) {
        BizMockExamSession session = new BizMockExamSession();
        session.setSessionToken(hashSessionToken(rawToken));
        session.setUserId(userId);
        session.setSubject(subject);
        session.setMode(mode);
        session.setQuestionIdsJson(writeQuestionIds(questionIds));
        session.setStartedAt(startedAt);
        session.setExpiresAt(expiresAt);
        session.setStatus(SESSION_ACTIVE);
        return session;
    }

    private Map<Long, MockQuestionActionVO> loadUserQuestionActions(Long userId, List<Long> questionIds) {
        if (userId == null || actionMapper == null) return Map.of();
        List<BizQuestionAction> saved = wrapPersist("题目动作读取失败",
                () -> actionMapper.selectByUserAndQuestionIds(userId, questionIds));
        return saved == null ? Map.of() : saved.stream().collect(Collectors.toMap(
                BizQuestionAction::getQuestionId,
                a -> new MockQuestionActionVO(a.getQuestionId(), Boolean.TRUE.equals(a.getFavorite()), Boolean.TRUE.equals(a.getMarked())),
                (left, right) -> right));
    }

    private List<BizQuestion> questionsForStart(
            Long userId, MockStartRequest req, String mode, String normLicense, String normRegion, String normTopic) {
        List<BizQuestion> listed = wrapPersist("题库查询失败", () -> questionQueryService.listBySubject(req.getSubject()));
        List<BizQuestion> subjectPool = listed == null ? new ArrayList<>() : listed.stream()
                .filter(Objects::nonNull).filter(q -> Objects.equals(q.getSubject(), req.getSubject()))
                .collect(Collectors.toCollection(ArrayList::new));
        List<BizQuestion> filtered = new ArrayList<>(QuestionQueryService.filterInMemory(subjectPool, normLicense, normRegion, normTopic));
        if (!req.isWrongBook()) {
            if ("SIMULATION".equals(mode) && ("A".equals(normLicense) || "B".equals(normLicense)
                    || "D".equals(normLicense) || "E".equals(normLicense) || "F".equals(normLicense))) {
                backfillGenericC1C2(req.getSubject(), subjectPool, filtered, normRegion, normTopic);
            }
            return filtered;
        }
        if (userId == null) throw new BusinessException(400, FORBIDDEN_PREFIX + "错题本练习需要登录");
        List<BizWrongBook> wrongBooks = wrapPersist("错题本查询失败", () ->
                wrongBookMapper.selectList(new LambdaQueryWrapper<BizWrongBook>().eq(BizWrongBook::getUserId, userId)));
        Set<Long> wrongIds = (wrongBooks == null ? List.<BizWrongBook>of() : wrongBooks).stream()
                .map(BizWrongBook::getQuestionId).filter(Objects::nonNull).collect(Collectors.toSet());
        return filtered.stream().filter(q -> Objects.equals(q.getSubject(), req.getSubject()) && q.getId() != null && wrongIds.contains(q.getId()))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    private void backfillGenericC1C2(Integer subject, List<BizQuestion> subjectPool, List<BizQuestion> filtered, String normRegion, String normTopic) {
        int required = requiredSimulationCount(subject);
        if (filtered.size() >= required) return;
        Set<Long> selectedIds = filtered.stream().map(BizQuestion::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        List<BizQuestion> backfillPool = subjectPool.stream()
                .filter(q -> q.getId() != null && !selectedIds.contains(q.getId()) && QuestionQueryService.isGenericC1C2(q))
                .filter(q -> QuestionQueryService.matchesRegionCode(q, normRegion) && QuestionQueryService.matchesSpecialTopic(q, normTopic))
                .collect(Collectors.toCollection(ArrayList::new));
        Collections.shuffle(backfillPool);
        int needed = required - filtered.size();
        for (int i = 0; i < Math.min(needed, backfillPool.size()); i++) filtered.add(backfillPool.get(i));
    }

    @Transactional(rollbackFor = Exception.class)
    public MockQuestionActionVO updateAction(Long userId, MockQuestionActionRequest req) {
        if (req == null) throw new BusinessException(400, ANSWER_INVALID_PREFIX + "题目动作不能为空");
        requireMockSubject(req.getSubject());
        if (userId == null) throw new BusinessException(400, FORBIDDEN_PREFIX + "用户不能为空");
        BizMockExamSession session = requireSession(userId, req.getSessionId(), req.getSubject());
        if (!parseQuestionIds(session.getQuestionIdsJson()).contains(req.getQuestionId())) {
            throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前考试");
        }
        try {
            int affected;
            if (req.isFavorite() || req.isMarked()) {
                affected = actionMapper == null ? 0 : actionMapper.upsertState(userId, req.getQuestionId(), req.isFavorite(), req.isMarked(), LocalDateTime.now());
                if (affected != 1) throw new BusinessException(400, ACTION_SAVE_FAILED_PREFIX + "动作保存失败");
            } else {
                affected = actionMapper == null ? -1 : actionMapper.delete(new LambdaQueryWrapper<BizQuestionAction>()
                        .eq(BizQuestionAction::getUserId, userId).eq(BizQuestionAction::getQuestionId, req.getQuestionId()));
                if (affected < 0) throw new BusinessException(400, ACTION_SAVE_FAILED_PREFIX + "动作保存失败");
            }
        } catch (BusinessException e) { throw e; } catch (RuntimeException e) { throw new BusinessException(400, ACTION_SAVE_FAILED_PREFIX + "动作保存失败"); }
        return new MockQuestionActionVO(req.getQuestionId(), req.isFavorite(), req.isMarked());
    }

    @Transactional(readOnly = true)
    public void validateTutorAccess(
            SecurityUser user, boolean publicEndpoint, String sourceContext,
            String sessionId, Long examId, Long questionId) {
        if (questionId == null) throw new BusinessException(400, QUESTION_NOT_FOUND_PREFIX + "题目编号不能为空");
        String context = sourceContext == null ? "" : sourceContext.trim().toUpperCase(Locale.ROOT);
        if (!"PRACTICE_FEEDBACK".equals(context) && !"EXAM_RESULT".equals(context) && !"WRONG_BOOK".equals(context)) {
            throw new BusinessException(400, "EXAM_TUTOR_CONTEXT_INVALID: 不支持的讲题场景");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Long authUserId = (user != null && user.getId() != null) ? user.getId() : null;
        if (authUserId != null) assertNoActiveSimulationContains(authUserId, questionId, now);
        if ("PRACTICE_FEEDBACK".equals(context)) {
            if (sessionId == null || sessionId.isBlank()) throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "缺少有效的练习会话");
            BizMockExamSession session = findSessionForTutor(publicEndpoint ? null : authUserId, publicEndpoint, sessionId, now);
            if (session == null) throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不存在或已失效");
            if (!publicEndpoint && !Objects.equals(session.getUserId(), authUserId)) throw new BusinessException(403, FORBIDDEN_PREFIX + "考试会话不属于当前用户");
            if ("SIMULATION".equalsIgnoreCase(session.getMode())) throw new BusinessException(400, MockExamService.TUTOR_FORBIDDEN_SIMULATION_CODE + ": 实战模拟交卷前暂不支持 AI 讲题，交卷后可一键复盘");
            if (!SESSION_ACTIVE.equals(session.getStatus()) || session.getExpiresAt() == null || !session.getExpiresAt().isAfter(now)) {
                throw new BusinessException(400, STATE_INVALID_PREFIX + "练习会话已结束或已过期");
            }
            if (!parseQuestionIds(session.getQuestionIdsJson()).contains(questionId)) throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前练习会话");
            return;
        }
        if ("EXAM_RESULT".equals(context)) {
            validateExamResultTutorAccess(publicEndpoint, authUserId, sessionId, examId, questionId, now);
            return;
        }
        if (publicEndpoint || authUserId == null) throw new BusinessException(400, FORBIDDEN_PREFIX + "错题本 AI 讲题需要学员登录");
    }

    private void validateExamResultTutorAccess(
            boolean publicEndpoint, Long authUserId, String sessionId, Long examId, Long questionId, LocalDateTime now) {
        if (publicEndpoint) {
            if (sessionId == null || sessionId.isBlank()) throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "公开交卷复盘必须提供有效的考试会话编号");
            validateSubmittedSessionForTutor(guestSessionStore.find(hashSessionToken(sessionId.trim()), now), questionId);
            return;
        }
        if (authUserId == null) throw new BusinessException(401, FORBIDDEN_PREFIX + "请先登录");
        if (examId != null) {
            BizMockExam exam = historyHydrator.loadOwnedExam(authUserId, examId);
            boolean matched = historyHydrator.parseDetails(exam.getDetailJson()).stream().anyMatch(d -> Objects.equals(d.getQuestionId(), questionId));
            if (!matched) throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前交卷记录");
            return;
        }
        if (sessionId != null && !sessionId.isBlank()) {
            BizMockExamSession session = findSessionForTutor(authUserId, false, sessionId, now);
            if (session != null && !Objects.equals(session.getUserId(), authUserId)) throw new BusinessException(403, FORBIDDEN_PREFIX + "考试会话不属于当前用户");
            validateSubmittedSessionForTutor(session, questionId);
            return;
        }
        throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "请提供有效的考试记录编号或已交卷会话编号");
    }

    private void validateSubmittedSessionForTutor(BizMockExamSession session, Long questionId) {
        if (session == null) throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不存在或已过期");
        if (SESSION_ACTIVE.equals(session.getStatus()) && "SIMULATION".equalsIgnoreCase(session.getMode())) {
            throw new BusinessException(400, MockExamService.TUTOR_FORBIDDEN_SIMULATION_CODE + ": 实战模拟交卷前暂不支持 AI 讲题，交卷后可一键复盘");
        }
        if (!SESSION_SUBMITTED.equals(session.getStatus())) {
            throw new BusinessException(400, STATE_INVALID_PREFIX + "请先交卷后再使用 AI 讲题复盘");
        }
        if (!parseQuestionIds(session.getQuestionIdsJson()).contains(questionId)) {
            throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前交卷记录");
        }
    }

    @Transactional(readOnly = true)
    public SubmittedGuestSession loadSubmittedGuestSession(String rawSessionId) {
        if (rawSessionId == null || rawSessionId.isBlank()) throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不能为空");
        BizMockExamSession session = guestSessionStore.find(hashSessionToken(rawSessionId.trim()), LocalDateTime.now(clock));
        if (session == null) throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不存在或已失效");
        if (!SESSION_SUBMITTED.equals(session.getStatus())) throw new BusinessException(400, STATE_INVALID_PREFIX + "考试尚未交卷，无法生成交卷复盘");
        return new SubmittedGuestSession(session.getSubject(), session.getMode(), List.copyOf(parseQuestionIds(session.getQuestionIdsJson())), session.getSubmittedAt());
    }

    void claimSession(BizMockExamSession session) {
        LocalDateTime now = LocalDateTime.now(clock);
        if (session.getUserId() == null) {
            guestSessionStore.claim(session.getSessionToken(), now);
            return;
        }
        int updated = wrapPersist("考试会话提交状态更新失败", () -> sessionMapper.markSubmittedIfActive(session.getId(), now, now));
        if (updated != 1) throw new BusinessException(400, STATE_INVALID_PREFIX + "考试会话已提交或已过期，不能重复交卷");
    }

    BizMockExamSession requireSession(Long userId, String rawToken, Integer subject) {
        return requireSession(userId, rawToken, subject, true);
    }

    BizMockExamSession requireSession(Long userId, String rawToken, Integer subject, boolean markExpired) {
        Integer requestSubject = requireMockSubject(subject);
        if (rawToken == null || rawToken.isBlank()) throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不能为空");
        String sessionToken = hashSessionToken(rawToken.trim());
        LocalDateTime now = LocalDateTime.now(clock);
        BizMockExamSession session = userId == null
                ? guestSessionStore.find(sessionToken, now)
                : wrapPersist("考试会话查询失败", () -> sessionMapper.selectOne(
                        new LambdaQueryWrapper<BizMockExamSession>().eq(BizMockExamSession::getSessionToken, sessionToken)));
        if (session == null) throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不存在或已失效");
        if (!Objects.equals(session.getUserId(), userId)) throw new BusinessException(403, FORBIDDEN_PREFIX + "考试会话不属于当前用户");
        if (!Objects.equals(session.getSubject(), requestSubject)) throw new BusinessException(400, SUBJECT_MISMATCH_PREFIX + "考试科目与会话不一致");
        if (!SESSION_ACTIVE.equals(session.getStatus())) throw new BusinessException(400, STATE_INVALID_PREFIX + "考试会话已提交或已失效");
        if (session.getExpiresAt() == null || !session.getExpiresAt().isAfter(now)) {
            if (userId == null) {
                if (markExpired) guestSessionStore.markExpired(sessionToken);
            } else if (markExpired) {
                wrapPersist("考试会话过期状态更新失败", () -> sessionMapper.markExpiredIfActive(session.getId(), now));
            }
            throw new BusinessException(400, STATE_INVALID_PREFIX + "考试会话已过期，请重新开始");
        }
        return session;
    }

    <T> void validateAnswerItems(Set<Long> expectedIds, List<T> answers, Function<T, Long> idReader, boolean requireAll) {
        MockExamHistoryHydrator.validateAnswerItems(expectedIds, answers, idReader, requireAll);
    }

    Set<Long> parseQuestionIds(String json) {
        return historyHydrator.parseQuestionIds(json);
    }

    int requiredSimulationCount(Integer subject) {
        return MockExamHistoryHydrator.requiredSimulationCount(subject);
    }

    static String hashSessionToken(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) hex.append(String.format(Locale.ROOT, "%02x", value));
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private <T> T wrapPersist(String message, java.util.function.Supplier<T> action) {
        try { return action.get(); }
        catch (BusinessException e) { throw e; }
        catch (RuntimeException e) { throw new BusinessException(400, PERSIST_FAILED_PREFIX + message); }
    }

    private void validateStartRequest(MockStartRequest req) {
        requireMockSubject(req == null ? null : req.getSubject());
        if (requestedQuestionCount(req) < 1) throw new BusinessException(400, QUESTION_COUNT_INVALID_MESSAGE);
        if (req.getStartQuestionNo() != null && req.getStartQuestionNo() < 1) throw new BusinessException(400, QUESTION_COUNT_INVALID_MESSAGE);
        if (req.getChapter() != null && req.getChapter().codePointCount(0, req.getChapter().length()) > 64) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "章节名称不能超过 64 个字符");
        }
        if (req.getSeedQuestionIds() != null && req.getSeedQuestionIds().size() > SmartDrillAssembler.MAX_SEED_QUESTIONS) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "种子题目最多支持 " + SmartDrillAssembler.MAX_SEED_QUESTIONS + " 道");
        }
    }

    private int requestedQuestionCount(MockStartRequest req) { return req == null || req.getQuestionCount() == null ? 20 : req.getQuestionCount(); }

    private String normalizeMode(String raw) {
        if (raw == null || raw.isBlank()) return "RANDOM";
        String mode = raw.trim().toUpperCase(Locale.ROOT);
        if ("RANDOM".equals(mode) || "SEQUENTIAL".equals(mode) || "SIMULATION".equals(mode) || MODE_SMART_DRILL.equals(mode)) return mode;
        throw new BusinessException(400, MODE_INVALID_PREFIX + "不支持的考试模式: " + raw);
    }

    private QuestionExamVO toExamVo(BizQuestion q) { QuestionExamVO vo = new QuestionExamVO(); BeanUtils.copyProperties(q, vo); return vo; }

    private String writeQuestionIds(List<Long> questionIds) {
        try { return objectMapper.writeValueAsString(questionIds); }
        catch (Exception e) { throw new BusinessException(400, PERSIST_FAILED_PREFIX + "考试会话创建失败"); }
    }

    private String newSessionToken() {
        byte[] bytes = new byte[32];
        SESSION_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private void assertNoActiveSimulationContains(Long userId, Long questionId, LocalDateTime now) {
        List<BizMockExamSession> activeSimulations = sessionMapper.selectList(
                new LambdaQueryWrapper<BizMockExamSession>()
                        .eq(BizMockExamSession::getUserId, userId).eq(BizMockExamSession::getStatus, SESSION_ACTIVE)
                        .eq(BizMockExamSession::getMode, "SIMULATION").gt(BizMockExamSession::getExpiresAt, now));
        if (activeSimulations == null || activeSimulations.isEmpty()) return;
        for (BizMockExamSession activeSim : activeSimulations) {
            if (activeSim == null || (activeSim.getExpiresAt() != null && !activeSim.getExpiresAt().isAfter(now))) continue;
            if (parseQuestionIds(activeSim.getQuestionIdsJson()).contains(questionId)) {
                throw new BusinessException(400, MockExamService.TUTOR_FORBIDDEN_SIMULATION_CODE + ": 实战模拟交卷前暂不支持 AI 讲题，交卷后可一键复盘");
            }
        }
    }

    private BizMockExamSession findSessionForTutor(Long userId, boolean publicEndpoint, String rawSessionId, LocalDateTime now) {
        String hashed = hashSessionToken(rawSessionId.trim());
        if (publicEndpoint || userId == null) return guestSessionStore.find(hashed, now);
        return sessionMapper.selectOne(new LambdaQueryWrapper<BizMockExamSession>().eq(BizMockExamSession::getSessionToken, hashed));
    }

    private static final class GuestSessionStore {
        private final Map<String, BizMockExamSession> sessions = new LinkedHashMap<>();

        synchronized void put(BizMockExamSession session, LocalDateTime now) {
            purge(now);
            if (sessions.size() >= MAX_GUEST_SESSION_COUNT) {
                Iterator<String> it = sessions.keySet().iterator();
                if (it.hasNext()) { it.next(); it.remove(); }
            }
            sessions.put(session.getSessionToken(), session);
        }

        synchronized BizMockExamSession find(String sessionToken, LocalDateTime now) { purge(now); return sessions.get(sessionToken); }

        synchronized void markExpired(String sessionToken) {
            BizMockExamSession s = sessions.get(sessionToken);
            if (s != null && SESSION_ACTIVE.equals(s.getStatus())) s.setStatus(SESSION_EXPIRED);
        }

        synchronized void claim(String sessionToken, LocalDateTime now) {
            purge(now);
            BizMockExamSession s = sessions.get(sessionToken);
            if (s == null) throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不存在或已失效");
            if (!SESSION_ACTIVE.equals(s.getStatus())) throw new BusinessException(400, STATE_INVALID_PREFIX + "考试会话已提交或已失效");
            if (s.getExpiresAt() == null || !s.getExpiresAt().isAfter(now)) {
                s.setStatus(SESSION_EXPIRED);
                throw new BusinessException(400, STATE_INVALID_PREFIX + "考试会话已过期，请重新开始");
            }
            s.setStatus(SESSION_SUBMITTED);
            s.setSubmittedAt(now);
        }

        private void purge(LocalDateTime now) {
            Iterator<Map.Entry<String, BizMockExamSession>> it = sessions.entrySet().iterator();
            while (it.hasNext()) {
                BizMockExamSession s = it.next().getValue();
                if (s == null || s.getExpiresAt() == null) { it.remove(); continue; }
                LocalDateTime retainUntil = s.getExpiresAt().plusMinutes(GUEST_SESSION_RETENTION_MINUTES);
                if (SESSION_SUBMITTED.equals(s.getStatus()) && s.getSubmittedAt() != null) {
                    LocalDateTime submittedUntil = s.getSubmittedAt().plusMinutes(GUEST_SUBMITTED_RETENTION_MINUTES);
                    if (submittedUntil.isAfter(retainUntil)) retainUntil = submittedUntil;
                }
                if (!retainUntil.isAfter(now)) it.remove();
            }
        }
    }
}
