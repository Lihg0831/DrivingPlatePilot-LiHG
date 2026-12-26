package com.jiakao.ydt.feedbackai.controller;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.feedback.dto.FeedbackAiTriageVO;
import com.jiakao.ydt.feedbackai.dto.FeedbackClusterVO;
import com.jiakao.ydt.feedbackai.dto.FeedbackReplyDraftRequest;
import com.jiakao.ydt.feedbackai.dto.FeedbackReplyDraftVO;
import com.jiakao.ydt.feedbackai.dto.FeedbackTriageRequest;
import com.jiakao.ydt.feedbackai.service.FeedbackAiTriageService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

/**
 * 平台反馈智能分诊、共性聚类与官方回复草稿接口（#9，严格仅 ADMIN 可访问）。
 */
@RestController
@RequestMapping("/ai/feedback")
public class FeedbackAiController {

    private final FeedbackAiTriageService triageService;
    private final AiRequestGuard aiRequestGuard;

    public FeedbackAiController(
            FeedbackAiTriageService triageService,
            AiRequestGuard aiRequestGuard) {
        this.triageService = Objects.requireNonNull(triageService, "triageService");
        this.aiRequestGuard = Objects.requireNonNull(aiRequestGuard, "aiRequestGuard");
    }

    @GetMapping("/clusters")
    @PreAuthorize("hasRole('ADMIN')")
    public R<List<FeedbackClusterVO>> clusters(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(defaultValue = "6") int limit) {
        SecurityUtils.requireUser();
        return R.ok(triageService.listClusters(days, limit));
    }

    @PostMapping("/{id}/triage")
    @PreAuthorize("hasRole('ADMIN')")
    public R<FeedbackAiTriageVO> triage(
            @PathVariable Long id,
            @RequestBody(required = false) FeedbackTriageRequest request) {
        SecurityUser admin = SecurityUtils.requireUser();
        aiRequestGuard.checkFeedbackCopilot(admin);
        return R.ok(triageService.triageFeedback(admin, id, request));
    }

    @PostMapping("/{id}/reply-draft")
    @PreAuthorize("hasRole('ADMIN')")
    public R<FeedbackReplyDraftVO> replyDraft(
            @PathVariable Long id,
            @RequestBody(required = false) FeedbackReplyDraftRequest request) {
        SecurityUser admin = SecurityUtils.requireUser();
        aiRequestGuard.checkFeedbackCopilot(admin);
        return R.ok(triageService.generateReplyDraft(admin, id, request));
    }
}
