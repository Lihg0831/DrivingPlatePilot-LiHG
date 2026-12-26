package com.jiakao.ydt.reviewinsight.controller;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.reviewinsight.dto.ReviewInsightVO;
import com.jiakao.ydt.reviewinsight.dto.WorkspaceReviewInsightVO;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * AI 口碑多维洞察公开查询与 B 端工作台刷新接口（#5）。
 */
@RestController
@RequestMapping("/reviews")
public class ReviewInsightController {

    private final ReviewInsightService reviewInsightService;
    private final AiRequestGuard requestGuard;

    public ReviewInsightController(
            ReviewInsightService reviewInsightService,
            AiRequestGuard requestGuard) {
        this.reviewInsightService = Objects.requireNonNull(reviewInsightService, "reviewInsightService");
        this.requestGuard = Objects.requireNonNull(requestGuard, "requestGuard");
    }

    @GetMapping("/public/insights")
    public R<ReviewInsightVO> publicInsight(
            @RequestParam String targetType,
            @RequestParam Long targetId) {
        return R.ok(reviewInsightService.getPublicInsight(targetType, targetId));
    }

    @GetMapping("/public/insights/batch")
    public R<Map<Long, ReviewInsightVO>> publicBatch(
            @RequestParam String targetType,
            @RequestParam(required = false) List<Long> ids) {
        return R.ok(reviewInsightService.getPublicBatch(targetType, ids));
    }

    @GetMapping("/insights/workspace")
    @PreAuthorize("hasAnyRole('SCHOOL','COACH','ADMIN')")
    public R<WorkspaceReviewInsightVO> workspaceInsight() {
        SecurityUser user = SecurityUtils.requireUser();
        return R.ok(reviewInsightService.getWorkspaceInsight(user));
    }

    @PostMapping("/insights/workspace/refresh")
    @PreAuthorize("hasAnyRole('SCHOOL','COACH','ADMIN')")
    public R<WorkspaceReviewInsightVO> refreshWorkspaceInsight() {
        SecurityUser user = SecurityUtils.requireUser();
        requestGuard.checkReviewInsightRefresh(user);
        return R.ok(reviewInsightService.refreshWorkspaceInsight(user));
    }
}
