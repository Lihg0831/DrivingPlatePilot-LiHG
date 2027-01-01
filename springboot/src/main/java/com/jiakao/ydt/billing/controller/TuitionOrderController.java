package com.jiakao.ydt.billing.controller;

import com.jiakao.ydt.billing.dto.TuitionOrderCreateRequest;
import com.jiakao.ydt.billing.dto.TuitionOrderVO;
import com.jiakao.ydt.billing.service.TuitionOrderService;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 学员选班下单、订单详情与未支付取消控制器（包 3 §4.3 / §5）。
 */
@RestController
@RequestMapping("/billing/orders")
public class TuitionOrderController {

    private final TuitionOrderService orderService;
    private final PublicRateLimitGuard publicRateLimitGuard;

    @Autowired
    public TuitionOrderController(
            TuitionOrderService orderService,
            @Autowired(required = false) PublicRateLimitGuard publicRateLimitGuard) {
        this.orderService = orderService;
        this.publicRateLimitGuard = publicRateLimitGuard;
    }

    public TuitionOrderController(TuitionOrderService orderService) {
        this(orderService, null);
    }

    @PostMapping
    @PreAuthorize("hasRole('STUDENT')")
    @AuditLog(
            module = "BILLING",
            action = "TUITION_ORDER_CREATE",
            resourceType = "TUITION_ORDER",
            resourceIdSpel = "#result?.data?.id",
            summarySpel = "'创建学费订单: packageId=' + (#req?.packageId ?: '')")
    public R<TuitionOrderVO> createOrder(
            @Valid @RequestBody TuitionOrderCreateRequest req,
            HttpServletRequest request) {
        SecurityUser actor = SecurityUtils.requireUser();
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkBillingOrderCreate(actor.getId());
        }
        String clientIp = ChatIdentityResolver.extractClientIp(request);
        return R.ok(orderService.createOrder(actor, req, clientIp));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','STUDENT')")
    public R<List<TuitionOrderVO>> listOrders(
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String status) {
        return R.ok(orderService.listOrders(SecurityUtils.requireUser(), schoolId, status));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','STUDENT')")
    public R<TuitionOrderVO> getOrderDetail(@PathVariable Long id) {
        return R.ok(orderService.getOrderDetail(SecurityUtils.requireUser(), id));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasRole('STUDENT')")
    @AuditLog(
            module = "BILLING",
            action = "TUITION_ORDER_CANCEL",
            resourceType = "TUITION_ORDER",
            resourceIdSpel = "#id",
            summarySpel = "'取消未支付学费订单 #' + #id")
    public R<TuitionOrderVO> cancelOrder(@PathVariable Long id) {
        return R.ok(orderService.cancelOrder(SecurityUtils.requireUser(), id));
    }
}
