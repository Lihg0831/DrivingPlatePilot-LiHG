package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.dto.ReviewAppealCreateRequest;
import com.jiakao.ydt.dto.ReviewAppealHandleRequest;
import com.jiakao.ydt.dto.ReviewAppealVO;
import com.jiakao.ydt.dto.SchoolReviewReplyRequest;
import com.jiakao.ydt.dto.StageReviewCreateRequest;
import com.jiakao.ydt.dto.StageReviewVO;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.ReviewOpsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 分阶段评价、驾校单次回复与评价申诉治理接口（包 2 §6.2 / AC-S2-10 / AC-S2-11）。
 */
@RestController
@RequiredArgsConstructor
public class ReviewOpsController {

    private final ReviewOpsService reviewOpsService;

    @PostMapping("/reviews/stage")
    @PreAuthorize("hasRole('STUDENT')")
    public R<StageReviewVO> submitStageReview(@Valid @RequestBody StageReviewCreateRequest req) {
        return R.ok(reviewOpsService.submitStageReview(SecurityUtils.requireUser(), req));
    }

    @GetMapping("/reviews/stage/mine")
    @PreAuthorize("hasRole('STUDENT')")
    public R<Map<String, Object>> myStageReviews() {
        return R.ok(reviewOpsService.myStageReviews(SecurityUtils.requireUser()));
    }

    @GetMapping("/reviews/public/stages")
    public R<List<StageReviewVO>> publicStageReviews(
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) Long coachId,
            @RequestParam(required = false) String stageCode,
            @RequestParam(defaultValue = "20") int limit) {
        return R.ok(reviewOpsService.listPublicStageReviews(schoolId, coachId, stageCode, limit));
    }

    @GetMapping("/reviews/school/manage")
    @PreAuthorize("hasAnyRole('SCHOOL','ADMIN')")
    public R<Page<StageReviewVO>> listSchoolManageReviews(
            @RequestParam(defaultValue = "FINAL_REVIEW") String reviewType,
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size) {
        return R.ok(reviewOpsService.listSchoolManageReviews(SecurityUtils.requireUser(), reviewType, current, size));
    }

    @PostMapping("/reviews/{reviewId}/reply")
    @PreAuthorize("hasRole('SCHOOL')")
    public R<Void> replyToFinalReview(
            @PathVariable Long reviewId,
            @Valid @RequestBody SchoolReviewReplyRequest req) {
        reviewOpsService.replyToFinalReview(SecurityUtils.requireUser(), reviewId, req);
        return R.ok();
    }

    @PostMapping("/reviews/stage/{stageReviewId}/reply")
    @PreAuthorize("hasRole('SCHOOL')")
    public R<Void> replyToStageReview(
            @PathVariable Long stageReviewId,
            @Valid @RequestBody SchoolReviewReplyRequest req) {
        reviewOpsService.replyToStageReview(SecurityUtils.requireUser(), stageReviewId, req);
        return R.ok();
    }

    @PostMapping({"/reviews/appeals", "/review-appeals"})
    @PreAuthorize("hasRole('SCHOOL')")
    public R<ReviewAppealVO> createAppeal(@Valid @RequestBody ReviewAppealCreateRequest req) {
        return R.ok(reviewOpsService.createAppeal(SecurityUtils.requireUser(), req));
    }

    @GetMapping({"/reviews/appeals", "/review-appeals"})
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Page<ReviewAppealVO>> listAppeals(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String status) {
        return R.ok(reviewOpsService.listAppeals(SecurityUtils.requireUser(), status, current, size));
    }

    @PutMapping({"/reviews/appeals/{id}/handle", "/review-appeals/{id}/handle"})
    @PreAuthorize("hasRole('ADMIN')")
    public R<ReviewAppealVO> handleAppeal(
            @PathVariable Long id,
            @RequestBody ReviewAppealHandleRequest req) {
        return R.ok(reviewOpsService.handleAppeal(SecurityUtils.requireUser(), id, req));
    }
}
