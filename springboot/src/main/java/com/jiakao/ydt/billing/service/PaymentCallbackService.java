package com.jiakao.ydt.billing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.dto.MockCashierConfirmRequest;
import com.jiakao.ydt.billing.dto.MockCashierInfoVO;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.gateway.LocalSandboxMockPaymentGateway;
import com.jiakao.ydt.billing.gateway.NotifyVerifyResult;
import com.jiakao.ydt.billing.gateway.PaymentGateway;
import com.jiakao.ydt.billing.gateway.PaymentGatewayRouter;
import com.jiakao.ydt.billing.gateway.TradeQueryResult;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 支付异步回调验签、本地安全沙箱收银台确认与主动状态同步服务（包 3 §3.3 / §5）。
 */
@Slf4j
@Service
public class PaymentCallbackService {

    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");

    private final PaymentGatewayRouter paymentGatewayRouter;
    private final PaymentProperties paymentProperties;
    private final PaymentSettlementService settlementService;
    private final BizPaymentTransactionMapper txMapper;
    private final BizTuitionOrderMapper orderMapper;
    private final BizTuitionBillMapper billMapper;
    private final SysSchoolMapper schoolMapper;
    private final PublicRateLimitGuard publicRateLimitGuard;
    private final Clock clock;

    @Autowired
    public PaymentCallbackService(
            PaymentGatewayRouter paymentGatewayRouter,
            PaymentProperties paymentProperties,
            PaymentSettlementService settlementService,
            BizPaymentTransactionMapper txMapper,
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            SysSchoolMapper schoolMapper,
            ObjectProvider<PublicRateLimitGuard> rateLimitGuardProvider) {
        this(
                paymentGatewayRouter,
                paymentProperties,
                settlementService,
                txMapper,
                orderMapper,
                billMapper,
                schoolMapper,
                rateLimitGuardProvider != null ? rateLimitGuardProvider.getIfAvailable() : null,
                Clock.system(SHANGHAI_ZONE));
    }

    public PaymentCallbackService(
            PaymentGatewayRouter paymentGatewayRouter,
            PaymentProperties paymentProperties,
            PaymentSettlementService settlementService,
            BizPaymentTransactionMapper txMapper,
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            SysSchoolMapper schoolMapper,
            PublicRateLimitGuard publicRateLimitGuard,
            Clock clock) {
        this.paymentGatewayRouter = Objects.requireNonNull(paymentGatewayRouter, "paymentGatewayRouter");
        this.paymentProperties = Objects.requireNonNull(paymentProperties, "paymentProperties");
        this.settlementService = Objects.requireNonNull(settlementService, "settlementService");
        this.txMapper = Objects.requireNonNull(txMapper, "txMapper");
        this.orderMapper = Objects.requireNonNull(orderMapper, "orderMapper");
        this.billMapper = Objects.requireNonNull(billMapper, "billMapper");
        this.schoolMapper = schoolMapper;
        this.publicRateLimitGuard = publicRateLimitGuard;
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    /**
     * 处理支付宝异步通知（严格不记录敏感密钥或完整签名载荷）。
     *
     * @return 按支付宝规范返回 {@code "success"} 或 {@code "failure"}
     */
    public String handleAlipayNotify(HttpServletRequest request, Map<String, String> params) {
        if (publicRateLimitGuard != null && request != null) {
            publicRateLimitGuard.checkAlipayNotify(request);
        }
        if (params == null || params.isEmpty()) {
            return "failure";
        }
        String outTradeNo = params.get("out_trade_no");
        try {
            NotifyVerifyResult verify = paymentGatewayRouter.getAlipayGateway().verifyNotify(params);
            if (verify == null || !verify.signatureValid()) {
                log.warn("alipay_notify_invalid_signature outTradeNo={}", outTradeNo);
                return "failure";
            }
            if (verify.outTradeNo() == null || verify.outTradeNo().isBlank()) {
                return "failure";
            }
            String tradeStatus = verify.tradeStatus();
            if ("PAID".equals(tradeStatus)) {
                BizPaymentTransaction settled = settlementService.confirmPaymentSucceeded(
                        verify.outTradeNo(),
                        verify.gatewayTradeNo(),
                        verify.buyerAmount(),
                        verify.paidAt(),
                        true,
                        verify.sanitizedPayload(),
                        "MATCHED");
                if ("MISMATCH".equals(settled.getReconcileStatus())) {
                    return "failure";
                }
                return "success";
            }
            if ("CLOSED".equals(tradeStatus)) {
                settlementService.markTransactionFailedOrClosed(verify.outTradeNo(), "CLOSED");
                return "success";
            }
            if ("PENDING".equals(tradeStatus)) {
                return "success";
            }
            return "failure";
        } catch (Throwable ex) {
            log.warn("alipay_notify_process_failed outTradeNo={} errorType={}",
                    outTradeNo, ex.getClass().getSimpleName());
            return "failure";
        }
    }

    /**
     * 查询本地安全沙箱模拟收银台信息（双门禁：isMockActive 且 provider == LOCAL_MOCK，并校验 HMAC sig & exp）。
     */
    public MockCashierInfoVO getMockCashierInfo(
            HttpServletRequest request,
            String outTradeNo,
            BigDecimal amount,
            String channel,
            long exp,
            String sig) {
        if (publicRateLimitGuard != null && request != null) {
            publicRateLimitGuard.checkMockCashier(request);
        }
        BizPaymentTransaction tx = verifyMockCashierAccess(outTradeNo, amount, channel, exp, sig);
        BizTuitionOrder order = orderMapper.selectById(tx.getOrderId());
        BizTuitionBill bill = billMapper.selectById(tx.getBillId());
        SysSchool school = (schoolMapper != null && tx.getSchoolId() != null)
                ? schoolMapper.selectById(tx.getSchoolId()) : null;
        String schoolName = school == null ? null
                : (school.getShortName() != null && !school.getShortName().isBlank()
                ? school.getShortName().trim() : school.getName());
        String returnUrl = paymentProperties.getAlipay() != null
                ? paymentProperties.getAlipay().getReturnUrl() : "/app/billing";

        return new MockCashierInfoVO(
                tx.getOutTradeNo(),
                order != null ? order.getOrderNo() : null,
                bill != null ? bill.getBillNo() : null,
                order != null ? order.getPackageName() : null,
                schoolName,
                bill != null ? bill.getPhaseNo() : null,
                bill != null ? bill.getPhaseTitle() : null,
                tx.getAmount(),
                tx.getChannel(),
                tx.getProvider(),
                tx.getStatus(),
                order != null ? order.getStatus() : null,
                bill != null ? bill.getStatus() : null,
                order != null ? order.getExpireTime() : null,
                returnUrl);
    }

    /**
     * 模拟收银台提交结果：SUCCESS 走幂等入账链路，FAILED / CANCEL 标记交易失败或关闭并保持账单 UNPAID。
     */
    public Map<String, Object> confirmMockCashier(HttpServletRequest request, MockCashierConfirmRequest req) {
        if (publicRateLimitGuard != null && request != null) {
            publicRateLimitGuard.checkMockCashier(request);
        }
        if (req == null) {
            throw new BusinessException(400, "请求参数不能为空");
        }
        BizPaymentTransaction tx = verifyMockCashierAccess(
                req.getOutTradeNo(), req.getAmount(), req.getChannel(), req.getExp(), req.getSig());

        String result = req.getResult() == null ? "" : req.getResult().trim().toUpperCase(Locale.ROOT);
        LocalSandboxMockPaymentGateway mockGateway = paymentGatewayRouter.getMockGateway();
        LocalDateTime now = LocalDateTime.now(clock);

        BizTuitionOrder order;
        BizTuitionBill bill;
        if ("SUCCESS".equals(result)) {
            String gwTradeNo = "MOCK_GW_" + tx.getOutTradeNo();
            mockGateway.markMockTradePaid(tx.getOutTradeNo(), gwTradeNo, tx.getAmount());
            tx = settlementService.confirmPaymentSucceeded(
                    tx.getOutTradeNo(),
                    gwTradeNo,
                    tx.getAmount(),
                    now,
                    true,
                    "{\"provider\":\"LOCAL_MOCK\",\"result\":\"SUCCESS\"}",
                    "MATCHED");
        } else if ("FAILED".equals(result) || "CANCEL".equals(result)) {
            String targetStatus = "FAILED".equals(result) ? "FAILED" : "CLOSED";
            mockGateway.markMockTradeClosed(tx.getOutTradeNo());
            settlementService.markTransactionFailedOrClosed(tx.getOutTradeNo(), targetStatus);
            tx = txMapper.selectByOutTradeNo(tx.getOutTradeNo());
        } else if ("PENDING".equals(result)) {
            mockGateway.markMockTradePending(tx.getOutTradeNo());
        } else {
            throw new BusinessException(400, "不支持的模拟支付结果: " + req.getResult());
        }

        order = orderMapper.selectById(tx.getOrderId());
        bill = billMapper.selectById(tx.getBillId());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("outTradeNo", tx.getOutTradeNo());
        out.put("txStatus", tx.getStatus());
        out.put("reconcileStatus", tx.getReconcileStatus());
        out.put("orderId", order != null ? order.getId() : null);
        out.put("orderNo", order != null ? order.getOrderNo() : null);
        out.put("orderStatus", order != null ? order.getStatus() : null);
        out.put("autoEnrolled", order != null ? order.getAutoEnrolled() : 0);
        out.put("billId", bill != null ? bill.getId() : null);
        out.put("billStatus", bill != null ? bill.getStatus() : null);
        out.put("returnUrl", paymentProperties.getAlipay() != null
                ? paymentProperties.getAlipay().getReturnUrl() : "/app/billing");
        return out;
    }

    /**
     * 主动查询账单最新待付交易网关状态并在已支付时立即完成入账。
     */
    @AuditLog(
            module = "BILLING",
            action = "PAYMENT_SYNC_STATUS",
            resourceType = "TUITION_BILL",
            resourceIdSpel = "#billId",
            summarySpel = "'主动同步账单支付状态 #' + #billId")
    public Map<String, Object> syncBillStatus(SecurityUser su, Long billId) {
        if (su == null) {
            throw new BusinessException(401, "请先登录");
        }
        if (billId == null || billId <= 0) {
            throw new BusinessException(400, "账单编号无效");
        }
        BizTuitionBill bill = billMapper.selectById(billId);
        if (bill == null) {
            throw new BusinessException(404, "账单不存在");
        }
        BizTuitionOrder order = orderMapper.selectById(bill.getOrderId());
        if (order == null) {
            throw new BusinessException(404, "订单不存在");
        }

        String role = su.getRoleCode();
        if (Roles.STUDENT.equals(role)) {
            if (!Objects.equals(bill.getStudentUserId(), su.getId())) {
                throw new BusinessException(403, "无权同步他人账单状态");
            }
        } else if (Roles.SCHOOL.equals(role)) {
            if (su.getSchoolId() == null || !Objects.equals(su.getSchoolId(), bill.getSchoolId())) {
                throw new BusinessException(403, "无权同步其他驾校账单状态");
            }
        } else if (!Roles.ADMIN.equals(role)) {
            throw new BusinessException(403, "无权同步账单支付状态");
        }

        BizPaymentTransaction latestTx = txMapper.selectOne(new LambdaQueryWrapper<BizPaymentTransaction>()
                .eq(BizPaymentTransaction::getBillId, billId)
                .orderByDesc(BizPaymentTransaction::getId)
                .last("LIMIT 1"));
        boolean synced = false;
        if (latestTx != null && ("WAIT_BUYER_PAY".equals(latestTx.getStatus()) || "INIT".equals(latestTx.getStatus()))) {
            PaymentGateway gw = paymentGatewayRouter.resolveForExistingProvider(latestTx.getProvider());
            TradeQueryResult qr = gw.queryTrade(latestTx.getOutTradeNo());
            if (qr != null && qr.found()) {
                if ("PAID".equals(qr.tradeStatus())) {
                    BigDecimal buyerAmt = qr.buyerAmount() != null ? qr.buyerAmount() : latestTx.getAmount();
                    settlementService.confirmPaymentSucceeded(
                            latestTx.getOutTradeNo(),
                            qr.gatewayTradeNo(),
                            buyerAmt,
                            qr.paidAt(),
                            true,
                            "{\"source\":\"SYNC_STATUS\"}",
                            "MATCHED");
                    synced = true;
                } else if ("CLOSED".equals(qr.tradeStatus())) {
                    settlementService.markTransactionFailedOrClosed(latestTx.getOutTradeNo(), "CLOSED");
                    synced = true;
                }
            }
        }

        BizTuitionBill refreshedBill = billMapper.selectById(billId);
        BizTuitionOrder refreshedOrder = orderMapper.selectById(bill.getOrderId());
        BizPaymentTransaction refreshedTx = latestTx != null
                ? txMapper.selectByOutTradeNo(latestTx.getOutTradeNo()) : null;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("billId", refreshedBill != null ? refreshedBill.getId() : billId);
        out.put("billNo", refreshedBill != null ? refreshedBill.getBillNo() : null);
        out.put("billStatus", refreshedBill != null ? refreshedBill.getStatus() : null);
        out.put("orderId", refreshedOrder != null ? refreshedOrder.getId() : null);
        out.put("orderNo", refreshedOrder != null ? refreshedOrder.getOrderNo() : null);
        out.put("orderStatus", refreshedOrder != null ? refreshedOrder.getStatus() : null);
        out.put("autoEnrolled", refreshedOrder != null ? refreshedOrder.getAutoEnrolled() : 0);
        out.put("outTradeNo", refreshedTx != null ? refreshedTx.getOutTradeNo() : null);
        out.put("txStatus", refreshedTx != null ? refreshedTx.getStatus() : null);
        out.put("synced", synced);
        return out;
    }

    private BizPaymentTransaction verifyMockCashierAccess(
            String outTradeNo,
            BigDecimal amount,
            String channel,
            long exp,
            String sig) {
        if (!paymentGatewayRouter.isMockActive()) {
            throw new BusinessException(403, "当前已启用正式支付通道，禁止访问本地模拟收银台");
        }
        LocalSandboxMockPaymentGateway mockGateway = paymentGatewayRouter.getMockGateway();
        if (!mockGateway.verifyMockSignature(outTradeNo, amount, channel, exp, sig)) {
            throw new BusinessException(403, "模拟收银台签名无效或已过期");
        }
        BizPaymentTransaction tx = txMapper.selectByOutTradeNo(outTradeNo.trim());
        if (tx == null) {
            throw new BusinessException(404, "支付交易不存在");
        }
        if (!LocalSandboxMockPaymentGateway.PROVIDER_LOCAL_MOCK.equals(tx.getProvider())) {
            throw new BusinessException(403, "非本地模拟支付交易禁止访问模拟收银台");
        }
        if (tx.getAmount() == null || amount == null
                || tx.getAmount().setScale(2, RoundingMode.HALF_UP)
                .compareTo(amount.setScale(2, RoundingMode.HALF_UP)) != 0) {
            throw new BusinessException(403, "模拟收银台金额校验失败");
        }
        return tx;
    }
}
