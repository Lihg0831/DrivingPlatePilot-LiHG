package com.jiakao.ydt.billing.controller;

import com.jiakao.ydt.billing.dto.MockCashierConfirmRequest;
import com.jiakao.ydt.billing.dto.MockCashierInfoVO;
import com.jiakao.ydt.billing.dto.PaymentLaunchRequest;
import com.jiakao.ydt.billing.dto.PaymentLaunchVO;
import com.jiakao.ydt.billing.dto.ReconcileSummaryVO;
import com.jiakao.ydt.billing.service.PaymentCallbackService;
import com.jiakao.ydt.billing.service.PaymentReconcileService;
import com.jiakao.ydt.billing.service.PaymentSettlementService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 支付发起、支付宝异步回调、本地安全沙箱收银台、状态同步与对账接口（包 3 §5）。
 */
@RestController
@RequiredArgsConstructor
public class PaymentController {

    private static final MediaType TEXT_PLAIN_UTF8 = new MediaType("text", "plain", StandardCharsets.UTF_8);

    private final PaymentSettlementService settlementService;
    private final PaymentCallbackService callbackService;
    private final PaymentReconcileService reconcileService;

    @PostMapping("/billing/bills/{billId}/pay")
    @PreAuthorize("hasRole('STUDENT')")
    public R<PaymentLaunchVO> launchPay(
            @PathVariable Long billId,
            @RequestBody(required = false) PaymentLaunchRequest req) {
        return R.ok(settlementService.launchPay(SecurityUtils.requireUser(), billId, req));
    }

    @PostMapping("/billing/bills/{billId}/sync-status")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','STUDENT')")
    public R<Map<String, Object>> syncBillStatus(@PathVariable Long billId) {
        return R.ok(callbackService.syncBillStatus(SecurityUtils.requireUser(), billId));
    }

    @PostMapping("/payments/alipay/notify")
    public ResponseEntity<String> alipayNotify(
            HttpServletRequest request,
            @RequestParam Map<String, String> params) {
        String body = callbackService.handleAlipayNotify(request, params);
        return ResponseEntity.ok().contentType(TEXT_PLAIN_UTF8).body(body);
    }

    @GetMapping("/payments/mock-cashier/info")
    public R<MockCashierInfoVO> mockCashierInfo(
            HttpServletRequest request,
            @RequestParam String outTradeNo,
            @RequestParam BigDecimal amount,
            @RequestParam String channel,
            @RequestParam long exp,
            @RequestParam String sig) {
        return R.ok(callbackService.getMockCashierInfo(request, outTradeNo, amount, channel, exp, sig));
    }

    @PostMapping("/payments/mock-cashier/confirm")
    public R<Map<String, Object>> mockCashierConfirm(
            HttpServletRequest request,
            @Valid @RequestBody MockCashierConfirmRequest req) {
        return R.ok(callbackService.confirmMockCashier(request, req));
    }

    @PostMapping({"/billing/reconcile/run", "/billing/admin/reconcile"})
    @PreAuthorize("hasRole('ADMIN')")
    public R<ReconcileSummaryVO> runReconcile() {
        return R.ok(reconcileService.runManualReconcile(SecurityUtils.requireUser()));
    }
}
