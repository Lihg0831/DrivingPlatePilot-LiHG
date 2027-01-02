package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.MockAnswerCheckRequest;
import com.jiakao.ydt.dto.MockAnswerCheckVO;
import com.jiakao.ydt.dto.MockExamResultVO;
import com.jiakao.ydt.dto.MockProgressRequest;
import com.jiakao.ydt.dto.MockProgressVO;
import com.jiakao.ydt.dto.MockQuestionActionRequest;
import com.jiakao.ydt.dto.MockQuestionActionVO;
import com.jiakao.ydt.dto.MockStartRequest;
import com.jiakao.ydt.dto.MockStartResponse;
import com.jiakao.ydt.dto.MockSubmitRequest;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.MockExamService;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.service.UserDisplayService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Objects;

/**
 * 模拟考试（学员练习；游客公开试做不落库）
 */
@RestController
@RequestMapping("/mock-exams")
public class MockExamController {

    private final MockExamService mockExamService;
    private final UserDisplayService userDisplayService;
    private final QuestionQueryService questionQueryService;
    private final AiRequestGuard aiRequestGuard;

    public MockExamController(MockExamService mockExamService, UserDisplayService userDisplayService) {
        this(mockExamService, userDisplayService, (QuestionQueryService) null, (AiRequestGuard) null);
    }

    @Autowired
    public MockExamController(
            MockExamService mockExamService,
            UserDisplayService userDisplayService,
            ObjectProvider<QuestionQueryService> questionQueryServiceProvider,
            ObjectProvider<AiRequestGuard> aiRequestGuardProvider) {
        this(
                mockExamService,
                userDisplayService,
                questionQueryServiceProvider == null ? null : questionQueryServiceProvider.getIfAvailable(),
                aiRequestGuardProvider == null ? null : aiRequestGuardProvider.getIfAvailable());
    }

    public MockExamController(
            MockExamService mockExamService,
            UserDisplayService userDisplayService,
            QuestionQueryService questionQueryService,
            AiRequestGuard aiRequestGuard) {
        this.mockExamService = mockExamService;
        this.userDisplayService = userDisplayService;
        this.questionQueryService = questionQueryService;
        this.aiRequestGuard = aiRequestGuard;
    }

    @GetMapping("/chapters")
    @PreAuthorize("hasRole('STUDENT')")
    public R<List<String>> chapters(@RequestParam(required = false) Integer subject) {
        if (subject != null && subject != 1 && subject != 4) {
            throw new BusinessException(400, "EXAM_SUBJECT_INVALID: 只支持科目一和科目四");
        }
        if (questionQueryService == null) {
            return R.ok(List.of());
        }
        List<String> raw = questionQueryService.chapters(subject);
        List<String> normalized = (raw == null ? List.<String>of() : raw).stream()
                .map(ChapterNameNormalizer::normalize)
                .filter(Objects::nonNull)
                .filter(s -> !s.isBlank())
                .distinct()
                .sorted()
                .toList();
        return R.ok(normalized);
    }

    @PostMapping("/public/start")
    public R<MockStartResponse> publicStart(@Valid @RequestBody MockStartRequest req) {
        if (req != null && req.getMode() != null && "SMART_DRILL".equalsIgnoreCase(req.getMode().trim())) {
            if (aiRequestGuard != null) {
                aiRequestGuard.checkGuestSmartDrill(ChatIdentityResolver.extractClientIp(currentServletRequest()));
            }
            if (req.getSeedQuestionIds() == null || req.getSeedQuestionIds().isEmpty()) {
                throw new BusinessException(400, "EXAM_FORBIDDEN: 游客模式仅支持基于本场错题的变体巩固");
            }
        }
        return R.ok(mockExamService.start(null, req));
    }

    @PostMapping("/public/submit")
    public R<MockExamResultVO> publicSubmit(@Valid @RequestBody MockSubmitRequest req) {
        return R.ok(mockExamService.submitGuest(req));
    }

    @PostMapping("/public/progress")
    public R<MockProgressVO> publicProgress(@Valid @RequestBody MockProgressRequest req) {
        return R.ok(mockExamService.progress(null, req));
    }

    @PostMapping("/public/check")
    public R<MockAnswerCheckVO> publicCheck(@Valid @RequestBody MockAnswerCheckRequest req) {
        return R.ok(mockExamService.check(null, req));
    }

    @PostMapping("/start")
    @PreAuthorize("hasRole('STUDENT')")
    public R<MockStartResponse> start(@Valid @RequestBody MockStartRequest req) {
        return R.ok(mockExamService.start(SecurityUtils.requireUser().getId(), req));
    }

    @PostMapping("/submit")
    @PreAuthorize("hasRole('STUDENT')")
    public R<MockExamResultVO> submit(@Valid @RequestBody MockSubmitRequest req) {
        BizMockExam exam = mockExamService.submit(SecurityUtils.requireUser().getId(), req);
        return R.ok(mockExamService.toResultVo(exam));
    }

    @PostMapping("/progress")
    @PreAuthorize("hasRole('STUDENT')")
    public R<MockProgressVO> progress(@Valid @RequestBody MockProgressRequest req) {
        return R.ok(mockExamService.progress(SecurityUtils.requireUser().getId(), req));
    }

    @PutMapping("/actions")
    @PreAuthorize("hasRole('STUDENT')")
    public R<MockQuestionActionVO> updateAction(@Valid @RequestBody MockQuestionActionRequest req) {
        return R.ok(mockExamService.updateAction(SecurityUtils.requireUser().getId(), req));
    }

    @PostMapping("/check")
    @PreAuthorize("hasRole('STUDENT')")
    public R<MockAnswerCheckVO> check(@Valid @RequestBody MockAnswerCheckRequest req) {
        return R.ok(mockExamService.check(SecurityUtils.requireUser().getId(), req));
    }

    @GetMapping("/records")
    @PreAuthorize("hasAnyRole('STUDENT','COACH')")
    public R<Page<BizMockExam>> records(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "100") long size,
            @RequestParam(required = false) Integer subject) {
        var page = mockExamService.pageRecords(SecurityUtils.requireUser(), current, size, subject);
        mockExamService.hydrateRecordDetails(page.getRecords());
        userDisplayService.fillMockExamStudents(page.getRecords());
        return R.ok(page);
    }

    private static HttpServletRequest currentServletRequest() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            return servletAttrs.getRequest();
        }
        return null;
    }
}
