package com.jiakao.ydt.questionai.controller;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.questionai.dto.BatchAnalysisDraftRequest;
import com.jiakao.ydt.questionai.dto.QuestionAnalysisDraftVO;
import com.jiakao.ydt.questionai.dto.QuestionAssistRequest;
import com.jiakao.ydt.questionai.dto.QuestionAssistVO;
import com.jiakao.ydt.questionai.dto.QuestionAuditRequest;
import com.jiakao.ydt.questionai.dto.QuestionAuditVO;
import com.jiakao.ydt.questionai.dto.QuestionSnapshotVO;
import com.jiakao.ydt.questionai.service.QuestionAiService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

/**
 * 题库 AI 编题质检助手与一键体检接口（#10A，严格仅 ADMIN 可访问）。
 */
@RestController
@RequestMapping("/ai/questions")
public class QuestionAiController {

    private final QuestionAiService questionAiService;
    private final AiRequestGuard aiRequestGuard;

    public QuestionAiController(
            QuestionAiService questionAiService,
            AiRequestGuard aiRequestGuard) {
        this.questionAiService = Objects.requireNonNull(questionAiService, "questionAiService");
        this.aiRequestGuard = Objects.requireNonNull(aiRequestGuard, "aiRequestGuard");
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public R<QuestionSnapshotVO> detail(@PathVariable Long id) {
        SecurityUtils.requireUser();
        return R.ok(questionAiService.getQuestionSnapshot(id));
    }

    @PostMapping("/assist")
    @PreAuthorize("hasRole('ADMIN')")
    public R<QuestionAssistVO> assist(@RequestBody QuestionAssistRequest request) {
        SecurityUser admin = SecurityUtils.requireUser();
        aiRequestGuard.checkQuestionCopilot(admin);
        return R.ok(questionAiService.assist(request));
    }

    @PostMapping("/audit")
    @PreAuthorize("hasRole('ADMIN')")
    public R<QuestionAuditVO> audit(@RequestBody(required = false) QuestionAuditRequest request) {
        SecurityUser admin = SecurityUtils.requireUser();
        aiRequestGuard.checkQuestionCopilot(admin);
        return R.ok(questionAiService.audit(request));
    }

    @PostMapping("/batch-analysis-drafts")
    @PreAuthorize("hasRole('ADMIN')")
    public R<List<QuestionAnalysisDraftVO>> batchAnalysisDrafts(@RequestBody BatchAnalysisDraftRequest request) {
        SecurityUser admin = SecurityUtils.requireUser();
        aiRequestGuard.checkQuestionCopilot(admin);
        return R.ok(questionAiService.batchAnalysisDrafts(request));
    }
}
