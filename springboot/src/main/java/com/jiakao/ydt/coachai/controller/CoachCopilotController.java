package com.jiakao.ydt.coachai.controller;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.coachai.dto.StudentPrepCardRequest;
import com.jiakao.ydt.coachai.dto.StudentPrepCardVO;
import com.jiakao.ydt.coachai.dto.TrainingCommentExpandRequest;
import com.jiakao.ydt.coachai.dto.TrainingCommentExpandVO;
import com.jiakao.ydt.coachai.service.StudentPrepCardService;
import com.jiakao.ydt.coachai.service.TrainingCommentExpandService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * 教练带教提效 AI 助手控制器（#7A 培训评语扩写 / #7B 学员备课卡）。
 */
@RestController
@RequestMapping("/ai/coach")
public class CoachCopilotController {

    private final TrainingCommentExpandService commentExpandService;
    private final StudentPrepCardService prepCardService;
    private final AiRequestGuard requestGuard;

    public CoachCopilotController(
            TrainingCommentExpandService commentExpandService,
            StudentPrepCardService prepCardService,
            AiRequestGuard requestGuard) {
        this.commentExpandService = Objects.requireNonNull(commentExpandService, "commentExpandService");
        this.prepCardService = Objects.requireNonNull(prepCardService, "prepCardService");
        this.requestGuard = Objects.requireNonNull(requestGuard, "requestGuard");
    }

    @PostMapping("/training-comment/expand")
    @PreAuthorize("hasAnyRole('COACH','SCHOOL','ADMIN')")
    public R<TrainingCommentExpandVO> expandTrainingComment(
            @RequestBody TrainingCommentExpandRequest request) {
        SecurityUser user = SecurityUtils.requireUser();
        requestGuard.checkCoachCopilot(user);
        return R.ok(commentExpandService.expand(user, request));
    }

    @PostMapping("/students/{studentId}/prep-card")
    @PreAuthorize("hasRole('COACH')")
    public R<StudentPrepCardVO> studentPrepCard(
            @PathVariable Long studentId,
            @RequestBody(required = false) StudentPrepCardRequest request) {
        SecurityUser user = SecurityUtils.requireUser();
        requestGuard.checkCoachCopilot(user);
        return R.ok(prepCardService.getPrepCard(user, studentId, request));
    }
}
