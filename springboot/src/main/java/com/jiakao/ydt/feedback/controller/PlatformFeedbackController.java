package com.jiakao.ydt.feedback.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.feedback.dto.FeedbackCategoryCatalog;
import com.jiakao.ydt.feedback.dto.FeedbackCreateRequest;
import com.jiakao.ydt.feedback.dto.FeedbackDetailVO;
import com.jiakao.ydt.feedback.dto.FeedbackReplyRequest;
import com.jiakao.ydt.feedback.dto.FeedbackSummaryVO;
import com.jiakao.ydt.feedback.service.PlatformFeedbackService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/feedback")
@RequiredArgsConstructor
public class PlatformFeedbackController {

    private final PlatformFeedbackService feedbackService;
    @Autowired(required = false)
    private PublicRateLimitGuard publicRateLimitGuard;

    @GetMapping("/categories")
    @PreAuthorize("isAuthenticated()")
    public R<List<FeedbackCategoryCatalog.CategoryOption>> categories() {
        SecurityUser su = SecurityUtils.requireUser();
        return R.ok(FeedbackCategoryCatalog.optionsForRole(su.getRoleCode()));
    }

    @GetMapping("/unread-count")
    @PreAuthorize("isAuthenticated()")
    public R<Map<String, Long>> unreadCount() {
        return R.ok(Map.of("unreadCount", feedbackService.unreadCount(SecurityUtils.requireUser())));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('STUDENT','COACH','SCHOOL')")
    public R<FeedbackDetailVO> submit(@RequestBody FeedbackCreateRequest req) {
        SecurityUser actor = SecurityUtils.requireUser();
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkFeedbackSubmit(actor.getId());
        }
        return R.ok(feedbackService.submit(actor, req));
    }

    @GetMapping("/my")
    @PreAuthorize("hasAnyRole('STUDENT','COACH','SCHOOL')")
    public R<Page<FeedbackSummaryVO>> listMine(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size) {
        return R.ok(feedbackService.listMyFeedbacks(SecurityUtils.requireUser(), current, size));
    }

    @GetMapping("/admin")
    @PreAuthorize("hasRole('ADMIN')")
    public R<Page<FeedbackSummaryVO>> listAdmin(
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String urgency,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String clusterKey,
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size) {
        return R.ok(feedbackService.listAdminInbox(
                SecurityUtils.requireUser(), role, category, urgency, status, clusterKey, current, size));
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public R<FeedbackDetailVO> detail(@PathVariable Long id) {
        return R.ok(feedbackService.getDetail(SecurityUtils.requireUser(), id));
    }

    @PostMapping("/{id}/replies")
    @PreAuthorize("isAuthenticated()")
    public R<FeedbackDetailVO> reply(@PathVariable Long id, @RequestBody FeedbackReplyRequest req) {
        return R.ok(feedbackService.addReply(SecurityUtils.requireUser(), id, req));
    }

    @PatchMapping("/{id}/resolve")
    @PreAuthorize("isAuthenticated()")
    public R<FeedbackDetailVO> resolve(@PathVariable Long id) {
        return R.ok(feedbackService.resolve(SecurityUtils.requireUser(), id));
    }
}
