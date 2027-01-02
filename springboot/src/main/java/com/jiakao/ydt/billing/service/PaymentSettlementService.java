package com.jiakao.ydt.billing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.jiakao.ydt.alert.event.StudentCoachAssignedEvent;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.dto.PaymentLaunchRequest;
import com.jiakao.ydt.billing.dto.PaymentLaunchVO;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizRefundRequest;
import com.jiakao.ydt.billing.entity.BizSchoolLedger;
import com.jiakao.ydt.billing.entity.BizTrainingAgreement;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.event.TuitionOrderPaidEvent;
import com.jiakao.ydt.billing.gateway.PaymentCreateCommand;
import com.jiakao.ydt.billing.gateway.PaymentGateway;
import com.jiakao.ydt.billing.gateway.PaymentGatewayRouter;
import com.jiakao.ydt.billing.gateway.PaymentLaunchResult;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizRefundRequestMapper;
import com.jiakao.ydt.billing.mapper.BizSchoolLedgerMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingAgreementMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.service.StudentWithdrawalBillingHook;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 支付发起、幂等入账结算、异常支付自动转退款、付费自动建档与超时关单核心服务（包 3 §4.2–4.3）。
 *
 * <p>所有写事务严格按规范顺序获取行锁：{@code biz_tuition_order -> biz_tuition_bill -> biz_payment_transaction}。</p>
 */
@Slf4j
@Service
public class PaymentSettlementService {

    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter NO_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final BizTuitionOrderMapper orderMapper;
    private final BizTuitionBillMapper billMapper;
    private final BizPaymentTransactionMapper txMapper;
    private final BizRefundRequestMapper refundMapper;
    private final BizSchoolLedgerMapper ledgerMapper;
    private final BizTrainingAgreementMapper agreementMapper;
    private final SysStudentMapper studentMapper;
    private final SysUserMapper userMapper;
    private final SysCoachMapper coachMapper;
    private final SysSchoolMapper schoolMapper;
    private final BizEnrollmentMapper enrollmentMapper;
    private final PaymentGatewayRouter paymentGatewayRouter;
    private final PaymentProperties paymentProperties;
    private final PublicRateLimitGuard publicRateLimitGuard;
    private final PiiCryptoService piiCryptoService;
    private final ApplicationEventPublisher eventPublisher;
    private final AlertNotificationService alertNotificationService;
    private final StudentWithdrawalBillingHook withdrawalBillingHook;
    private final BizTrainingPackageMapper packageMapper;
    private final Clock clock;

    @Autowired
    public PaymentSettlementService(
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            BizPaymentTransactionMapper txMapper,
            BizRefundRequestMapper refundMapper,
            BizSchoolLedgerMapper ledgerMapper,
            BizTrainingAgreementMapper agreementMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            BizEnrollmentMapper enrollmentMapper,
            PaymentGatewayRouter paymentGatewayRouter,
            PaymentProperties paymentProperties,
            ObjectProvider<PublicRateLimitGuard> rateLimitGuardProvider,
            ObjectProvider<PiiCryptoService> piiCryptoServiceProvider,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider,
            ObjectProvider<AlertNotificationService> alertNotificationServiceProvider,
            ObjectProvider<StudentWithdrawalBillingHook> withdrawalBillingHookProvider,
            ObjectProvider<BizTrainingPackageMapper> packageMapperProvider) {
        this(
                orderMapper,
                billMapper,
                txMapper,
                refundMapper,
                ledgerMapper,
                agreementMapper,
                studentMapper,
                userMapper,
                coachMapper,
                schoolMapper,
                enrollmentMapper,
                paymentGatewayRouter,
                paymentProperties,
                rateLimitGuardProvider != null ? rateLimitGuardProvider.getIfAvailable() : null,
                piiCryptoServiceProvider != null ? piiCryptoServiceProvider.getIfAvailable() : null,
                eventPublisherProvider != null ? eventPublisherProvider.getIfAvailable() : null,
                alertNotificationServiceProvider != null ? alertNotificationServiceProvider.getIfAvailable() : null,
                withdrawalBillingHookProvider != null ? withdrawalBillingHookProvider.getIfAvailable() : null,
                packageMapperProvider != null ? packageMapperProvider.getIfAvailable() : null,
                Clock.system(SHANGHAI_ZONE));
    }

    public PaymentSettlementService(
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            BizPaymentTransactionMapper txMapper,
            BizRefundRequestMapper refundMapper,
            BizSchoolLedgerMapper ledgerMapper,
            BizTrainingAgreementMapper agreementMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            BizEnrollmentMapper enrollmentMapper,
            PaymentGatewayRouter paymentGatewayRouter,
            PaymentProperties paymentProperties,
            PublicRateLimitGuard publicRateLimitGuard,
            PiiCryptoService piiCryptoService,
            ApplicationEventPublisher eventPublisher,
            AlertNotificationService alertNotificationService,
            StudentWithdrawalBillingHook withdrawalBillingHook,
            Clock clock) {
        this(orderMapper, billMapper, txMapper, refundMapper, ledgerMapper, agreementMapper,
                studentMapper, userMapper, coachMapper, schoolMapper, enrollmentMapper,
                paymentGatewayRouter, paymentProperties, publicRateLimitGuard, piiCryptoService,
                eventPublisher, alertNotificationService, withdrawalBillingHook, null, clock);
    }

    public PaymentSettlementService(
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            BizPaymentTransactionMapper txMapper,
            BizRefundRequestMapper refundMapper,
            BizSchoolLedgerMapper ledgerMapper,
            BizTrainingAgreementMapper agreementMapper,
            SysStudentMapper studentMapper,
            SysUserMapper userMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            BizEnrollmentMapper enrollmentMapper,
            PaymentGatewayRouter paymentGatewayRouter,
            PaymentProperties paymentProperties,
            PublicRateLimitGuard publicRateLimitGuard,
            PiiCryptoService piiCryptoService,
            ApplicationEventPublisher eventPublisher,
            AlertNotificationService alertNotificationService,
            StudentWithdrawalBillingHook withdrawalBillingHook,
            BizTrainingPackageMapper packageMapper,
            Clock clock) {
        this.orderMapper = Objects.requireNonNull(orderMapper, "orderMapper");
        this.billMapper = Objects.requireNonNull(billMapper, "billMapper");
        this.txMapper = Objects.requireNonNull(txMapper, "txMapper");
        this.refundMapper = Objects.requireNonNull(refundMapper, "refundMapper");
        this.ledgerMapper = Objects.requireNonNull(ledgerMapper, "ledgerMapper");
        this.agreementMapper = agreementMapper;
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.coachMapper = coachMapper;
        this.schoolMapper = schoolMapper;
        this.enrollmentMapper = Objects.requireNonNull(enrollmentMapper, "enrollmentMapper");
        this.paymentGatewayRouter = Objects.requireNonNull(paymentGatewayRouter, "paymentGatewayRouter");
        this.paymentProperties = Objects.requireNonNull(paymentProperties, "paymentProperties");
        this.publicRateLimitGuard = publicRateLimitGuard;
        this.piiCryptoService = piiCryptoService;
        this.eventPublisher = eventPublisher;
        this.alertNotificationService = alertNotificationService;
        this.withdrawalBillingHook = withdrawalBillingHook;
        this.packageMapper = packageMapper;
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    /**
     * 用于标识订单超时关闭并提交关闭状态的异常（继承 BusinessException 以保持统一 400 语义）。
     */
    public static class OrderExpiredException extends BusinessException {
        public OrderExpiredException(String message) {
            super(400, message);
        }
    }

    @AuditLog(
            module = "BILLING",
            action = "PAYMENT_LAUNCH",
            resourceType = "TUITION_BILL",
            resourceIdSpel = "#billId",
            summarySpel = "'发起账单支付 #' + #billId")
    @Transactional(rollbackFor = Exception.class, noRollbackFor = OrderExpiredException.class)
    public PaymentLaunchVO launchPay(SecurityUser su, Long billId, PaymentLaunchRequest req) {
        if (su == null || !Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员本人可发起学费支付");
        }
        if (billId == null || billId <= 0) {
            throw new BusinessException(400, "账单编号无效");
        }
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkPaymentLaunch(su.getId());
        }

        BizTuitionBill billRef = billMapper.selectById(billId);
        if (billRef == null) {
            throw new BusinessException(404, "学费账单不存在");
        }

        // Canonical lock order: order -> bill
        BizTuitionOrder order = orderMapper.selectByIdForUpdate(billRef.getOrderId());
        if (order == null) {
            throw new BusinessException(404, "关联学费订单不存在");
        }
        BizTuitionBill bill = billMapper.selectByIdForUpdate(billId);
        if (bill == null) {
            throw new BusinessException(404, "学费账单不存在");
        }

        if (!Objects.equals(bill.getStudentUserId(), su.getId())
                || !Objects.equals(order.getStudentUserId(), su.getId())) {
            throw new BusinessException(403, "无权支付他人学费账单");
        }

        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, su.getId()));
        if (st != null && st.getSchoolId() != null && !Objects.equals(st.getSchoolId(), order.getSchoolId())) {
            throw new BusinessException(400, "您已报名其他驾校，当前无法支付该订单");
        }

        if (!"PENDING_PAY".equals(order.getStatus()) && !"PARTIAL_PAID".equals(order.getStatus())) {
            throw new BusinessException(400, "当前订单状态不允许发起支付");
        }
        if (!"UNPAID".equals(bill.getStatus()) && !"PAYING".equals(bill.getStatus())) {
            throw new BusinessException(400, "该期账单已支付或已关闭");
        }

        int phaseNo = bill.getPhaseNo() == null ? 1 : bill.getPhaseNo();
        if (phaseNo > 1) {
            BizTuitionBill prevBill = billMapper.selectByOrderIdAndPhase(order.getId(), phaseNo - 1);
            if (prevBill == null || !"PAID".equals(prevBill.getStatus())) {
                throw new BusinessException(400, "请先完成第 " + (phaseNo - 1) + " 期账单支付");
            }
        }

        LocalDateTime now = LocalDateTime.now(clock);
        int expireMinutes = Math.max(1, paymentProperties.getOrderExpireMinutes());
        LocalDateTime windowExpire = now.plusMinutes(expireMinutes);
        LocalDateTime timeExpire;
        if ("PENDING_PAY".equals(order.getStatus()) && phaseNo == 1 && order.getExpireTime() != null) {
            if (!order.getExpireTime().isAfter(now)) {
                closeOrderAndChildren(order, now);
                throw new OrderExpiredException("订单已超过支付有效期并自动关闭，请重新下单");
            }
            timeExpire = order.getExpireTime().isBefore(windowExpire) ? order.getExpireTime() : windowExpire;
        } else {
            timeExpire = windowExpire;
        }

        String channel = (req != null && "WAP_H5".equalsIgnoreCase(trimOrNull(req.getChannel())))
                ? "WAP_H5" : "PC_PAGE";
        String outTradeNo = generateNo("PAY", now);
        String subject = (order.getPackageName() != null ? order.getPackageName() : "驾校培训班型")
                + " - " + (bill.getPhaseTitle() != null ? bill.getPhaseTitle() : ("第" + phaseNo + "期"));
        String body = "订单号:" + order.getOrderNo() + " 账单号:" + bill.getBillNo();
        String configuredReturnUrl = paymentProperties.getAlipay() != null
                ? paymentProperties.getAlipay().getReturnUrl() : null;
        String notifyUrl = paymentProperties.getAlipay() != null
                ? paymentProperties.getAlipay().getNotifyUrl() : null;
        String safeReturnUrl = resolveSafeReturnUrl(req != null ? req.getReturnUrl() : null, configuredReturnUrl);

        PaymentGateway gateway = paymentGatewayRouter.resolveActiveGateway();
        PaymentCreateCommand cmd = new PaymentCreateCommand(
                outTradeNo,
                bill.getAmount(),
                subject,
                body,
                timeExpire,
                safeReturnUrl,
                notifyUrl);
        PaymentLaunchResult launchResult = "WAP_H5".equals(channel)
                ? gateway.createWapPay(cmd)
                : gateway.createPagePay(cmd);

        BizPaymentTransaction tx = new BizPaymentTransaction();
        tx.setOutTradeNo(outTradeNo);
        tx.setOrderId(order.getId());
        tx.setBillId(bill.getId());
        tx.setSchoolId(order.getSchoolId());
        tx.setStudentUserId(order.getStudentUserId());
        tx.setProvider(launchResult.providerCode());
        tx.setChannel(launchResult.channel());
        tx.setAmount(bill.getAmount());
        tx.setStatus("WAIT_BUYER_PAY");
        tx.setNotifyVerified(0);
        tx.setReconcileStatus("PENDING");
        tx.setCreateTime(now);
        tx.setUpdateTime(now);
        txMapper.insert(tx);

        if (!"PAYING".equals(bill.getStatus())) {
            bill.setStatus("PAYING");
            bill.setUpdateTime(now);
            billMapper.updateById(bill);
        }

        return new PaymentLaunchVO(
                outTradeNo,
                order.getOrderNo(),
                bill.getId(),
                bill.getBillNo(),
                bill.getPhaseNo(),
                launchResult.providerCode(),
                launchResult.channel(),
                launchResult.payActionType(),
                launchResult.payUrl(),
                launchResult.formHtml(),
                bill.getAmount(),
                launchResult.expireAt());
    }

    /**
     * 支付成功幂等入账结算（供异步回调、模拟收银台确认、主动同步与定时对账复用）。
     */
    @Transactional(rollbackFor = Exception.class)
    public BizPaymentTransaction confirmPaymentSucceeded(
            String outTradeNo,
            String gatewayTradeNo,
            BigDecimal buyerAmount,
            LocalDateTime paidAt,
            boolean notifyVerified,
            String notifyPayload,
            String reconcileStatusOnSuccess) {
        if (outTradeNo == null || outTradeNo.isBlank()) {
            throw new BusinessException(400, "商户交易号不能为空");
        }
        BizPaymentTransaction txRef = txMapper.selectByOutTradeNo(outTradeNo.trim());
        if (txRef == null) {
            throw new BusinessException(404, "支付交易不存在");
        }

        // Canonical lock order: order -> bill -> tx
        BizTuitionOrder order = orderMapper.selectByIdForUpdate(txRef.getOrderId());
        if (order == null) {
            throw new BusinessException(404, "关联学费订单不存在");
        }
        BizTuitionBill bill = billMapper.selectByIdForUpdate(txRef.getBillId());
        if (bill == null) {
            throw new BusinessException(404, "关联学费账单不存在");
        }
        BizPaymentTransaction tx = txMapper.selectByOutTradeNoForUpdate(txRef.getOutTradeNo());
        if (tx == null) {
            throw new BusinessException(404, "支付交易不存在");
        }

        if ("SUCCESS".equals(tx.getStatus())) {
            return tx;
        }

        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime effectivePaidAt = paidAt != null ? paidAt : now;
        BigDecimal normalizedBuyerAmount = buyerAmount != null
                ? buyerAmount.setScale(2, RoundingMode.HALF_UP) : null;
        BigDecimal expectedAmount = safeDecimal(tx.getAmount()).setScale(2, RoundingMode.HALF_UP);

        if (normalizedBuyerAmount == null || normalizedBuyerAmount.compareTo(expectedAmount) != 0) {
            tx.setGatewayTradeNo(trimToMax(gatewayTradeNo, 64));
            tx.setBuyerAmount(normalizedBuyerAmount);
            tx.setNotifyPayload(trimToMax(notifyPayload, 2000));
            tx.setReconcileStatus("MISMATCH");
            tx.setLastReconciledAt(now);
            tx.setUpdateTime(now);
            txMapper.updateById(tx);
            log.warn("payment_amount_mismatch outTradeNo={} expected={} actual={}",
                    tx.getOutTradeNo(), expectedAmount, normalizedBuyerAmount);
            return tx;
        }

        // Anomaly guard: DUPLICATE_PAID / CLOSED_ORDER_PAID / SCHOOL_CONFLICT
        SysStudent student = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, order.getStudentUserId()));
        String anomalyCode = detectAnomaly(order, bill, student);
        if (anomalyCode != null) {
            tx.setStatus("SUCCESS");
            tx.setGatewayTradeNo(trimToMax(gatewayTradeNo, 64));
            tx.setBuyerAmount(normalizedBuyerAmount);
            tx.setNotifyVerified(notifyVerified ? 1 : 0);
            tx.setNotifyPayload(trimToMax(notifyPayload, 2000));
            tx.setReconcileStatus(anomalyCode);
            tx.setPaidAt(effectivePaidAt);
            tx.setLastReconciledAt(now);
            tx.setUpdateTime(now);
            txMapper.updateById(tx);

            if (refundMapper.countActiveByPaymentTxId(tx.getId()) == 0) {
                BizRefundRequest refundReq = new BizRefundRequest();
                refundReq.setRefundNo(generateNo("RF", now));
                refundReq.setOrderId(order.getId());
                refundReq.setBillId(bill.getId());
                refundReq.setPaymentTxId(tx.getId());
                refundReq.setSchoolId(order.getSchoolId());
                refundReq.setStudentUserId(order.getStudentUserId());
                refundReq.setRefundAmount(expectedAmount);
                refundReq.setReason(resolveAnomalyReason(anomalyCode));
                refundReq.setStatus("PENDING");
                refundReq.setCreateTime(now);
                refundReq.setUpdateTime(now);
                refundMapper.insert(refundReq);
            }
            notifyAnomalyParticipants(order, tx, anomalyCode);
            log.warn("payment_anomaly_intercepted outTradeNo={} anomalyCode={}", tx.getOutTradeNo(), anomalyCode);
            return tx;
        }

        // Normal credit path
        tx.setStatus("SUCCESS");
        tx.setGatewayTradeNo(trimToMax(gatewayTradeNo, 64));
        tx.setBuyerAmount(normalizedBuyerAmount);
        tx.setNotifyVerified(notifyVerified ? 1 : 0);
        tx.setNotifyPayload(trimToMax(notifyPayload, 2000));
        tx.setReconcileStatus(reconcileStatusOnSuccess != null ? reconcileStatusOnSuccess : "MATCHED");
        tx.setPaidAt(effectivePaidAt);
        tx.setLastReconciledAt(now);
        tx.setUpdateTime(now);
        txMapper.updateById(tx);

        bill.setPaidAmount(expectedAmount);
        bill.setStatus("PAID");
        bill.setPaidAt(effectivePaidAt);
        bill.setUpdateTime(now);
        billMapper.updateById(bill);

        // Close sibling WAIT_BUYER_PAY/INIT transactions on this bill
        List<BizPaymentTransaction> openBillTxs = txMapper.selectOpenByBillIdForUpdate(bill.getId());
        if (openBillTxs != null) {
            for (BizPaymentTransaction other : openBillTxs) {
                if (other != null && !Objects.equals(other.getId(), tx.getId())
                        && ("INIT".equals(other.getStatus()) || "WAIT_BUYER_PAY".equals(other.getStatus()))) {
                    other.setStatus("CLOSED");
                    other.setUpdateTime(now);
                    txMapper.updateById(other);
                }
            }
        }

        // Recalculate order paid amount & status
        List<BizTuitionBill> allBills = billMapper.selectByOrderIdForUpdate(order.getId());
        BigDecimal totalPaid = BigDecimal.ZERO;
        boolean allBillsSettled = allBills != null && !allBills.isEmpty();
        if (allBills != null && !allBills.isEmpty()) {
            for (BizTuitionBill b : allBills) {
                if (b == null) {
                    continue;
                }
                if (Objects.equals(b.getId(), bill.getId())) {
                    totalPaid = totalPaid.add(expectedAmount);
                } else {
                    totalPaid = totalPaid.add(safeDecimal(b.getPaidAmount()));
                    if (!isBillPaidOrAfter(b.getStatus())) {
                        allBillsSettled = false;
                    }
                }
            }
        } else {
            totalPaid = safeDecimal(order.getPaidAmount()).add(expectedAmount);
            allBillsSettled = totalPaid.compareTo(safeDecimal(order.getTotalAmount())) >= 0;
        }
        order.setPaidAmount(totalPaid);
        if (allBillsSettled || totalPaid.compareTo(safeDecimal(order.getTotalAmount())) >= 0) {
            order.setStatus("PAID");
            if (order.getPaidAt() == null) {
                order.setPaidAt(effectivePaidAt);
            }
        } else {
            order.setStatus("PARTIAL_PAID");
        }
        order.setUpdateTime(now);
        orderMapper.updateById(order);

        // Auto-enroll if first payment & student has not enrolled at any school yet
        if ((order.getAutoEnrolled() == null || order.getAutoEnrolled() == 0)
                && student != null && student.getSchoolId() == null) {
            performAutoEnroll(order, student, now);
        }

        BigDecimal insurancePremiumForBill = resolveInsurancePremiumForBill(order, bill, expectedAmount);

        // Record TUITION_INCOME in school ledger (idempotent via select + uk_ledger_entry_ref)
        insertIncomeLedgerSafely(order, bill, tx, expectedAmount, insurancePremiumForBill, now);

        if (eventPublisher != null) {
            BigDecimal totalOrderInsurance = Integer.valueOf(1).equals(order.getInsuranceSelected())
                    ? resolveOrderInsurancePremiumYuan(order)
                    : BigDecimal.ZERO;
            eventPublisher.publishEvent(new TuitionOrderPaidEvent(
                    order.getId(),
                    order.getOrderNo(),
                    order.getSchoolId(),
                    order.getPackageId(),
                    order.getStudentUserId(),
                    order.getStudentId(),
                    order.getLicenseType(),
                    order.getInsuranceSelected(),
                    totalOrderInsurance,
                    order.getTotalAmount(),
                    order.getPaidAmount(),
                    effectivePaidAt));
        }

        notifyNormalPayment(order, bill, expectedAmount);
        return tx;
    }

    /**
     * 标记未完成交易为 FAILED 或 CLOSED，并在无其他待付交易时将 PAYING 账单回退为 UNPAID。
     */
    @Transactional(rollbackFor = Exception.class)
    public void markTransactionFailedOrClosed(String outTradeNo, String targetTxStatus) {
        if (outTradeNo == null || outTradeNo.isBlank()) {
            return;
        }
        BizPaymentTransaction txRef = txMapper.selectByOutTradeNo(outTradeNo.trim());
        if (txRef == null) {
            return;
        }
        BizTuitionOrder order = orderMapper.selectByIdForUpdate(txRef.getOrderId());
        BizTuitionBill bill = billMapper.selectByIdForUpdate(txRef.getBillId());
        BizPaymentTransaction tx = txMapper.selectByOutTradeNoForUpdate(txRef.getOutTradeNo());
        if (tx == null || "SUCCESS".equals(tx.getStatus())) {
            return;
        }
        if (!"WAIT_BUYER_PAY".equals(tx.getStatus()) && !"INIT".equals(tx.getStatus())) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        String finalStatus = "FAILED".equalsIgnoreCase(targetTxStatus) ? "FAILED" : "CLOSED";
        tx.setStatus(finalStatus);
        tx.setLastReconciledAt(now);
        tx.setUpdateTime(now);
        txMapper.updateById(tx);

        if (bill != null && "PAYING".equals(bill.getStatus())) {
            List<BizPaymentTransaction> remainingOpen = txMapper.selectOpenByBillIdForUpdate(bill.getId());
            boolean hasOtherOpen = remainingOpen != null && remainingOpen.stream()
                    .anyMatch(t -> t != null && !Objects.equals(t.getId(), tx.getId())
                            && ("INIT".equals(t.getStatus()) || "WAIT_BUYER_PAY".equals(t.getStatus())));
            if (!hasOtherOpen) {
                bill.setStatus(order != null && ("CANCELLED".equals(order.getStatus()) || "CLOSED".equals(order.getStatus()))
                        ? "CLOSED" : "UNPAID");
                bill.setUpdateTime(now);
                billMapper.updateById(bill);
            }
        }
    }

    /**
     * 对账关闭已过期且零付款的 PENDING_PAY 订单。
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean closeExpiredOrderIfStillUnpaid(Long orderId) {
        if (orderId == null) {
            return false;
        }
        BizTuitionOrder order = orderMapper.selectByIdForUpdate(orderId);
        if (order == null || !"PENDING_PAY".equals(order.getStatus())) {
            return false;
        }
        if (safeDecimal(order.getPaidAmount()).compareTo(BigDecimal.ZERO) > 0) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (order.getExpireTime() == null || order.getExpireTime().isAfter(now)) {
            return false;
        }
        closeOrderAndChildren(order, now);
        return true;
    }

    private void closeOrderAndChildren(BizTuitionOrder order, LocalDateTime now) {
        List<BizTuitionBill> bills = billMapper.selectByOrderIdForUpdate(order.getId());
        if (bills != null) {
            for (BizTuitionBill b : bills) {
                if (b != null && ("UNPAID".equals(b.getStatus()) || "PAYING".equals(b.getStatus()))) {
                    b.setStatus("CLOSED");
                    b.setUpdateTime(now);
                    billMapper.updateById(b);
                }
            }
        }
        List<BizPaymentTransaction> openTxs = txMapper.selectOpenByOrderIdForUpdate(order.getId());
        if (openTxs != null) {
            for (BizPaymentTransaction t : openTxs) {
                if (t != null && ("INIT".equals(t.getStatus()) || "WAIT_BUYER_PAY".equals(t.getStatus()))) {
                    t.setStatus("CLOSED");
                    t.setUpdateTime(now);
                    txMapper.updateById(t);
                }
            }
        }
        order.setStatus("CLOSED");
        order.setUpdateTime(now);
        orderMapper.updateById(order);
    }

    private void performAutoEnroll(BizTuitionOrder order, SysStudent student, LocalDateTime now) {
        SysUser user = userMapper.selectById(order.getStudentUserId());
        if (user == null) {
            return;
        }
        Long resolvedCoachId = resolveCoachIdForOrder(order);

        String applicantName = trimOrNull(order.getApplicantName());
        if (applicantName != null
                && (user.getNickname() == null || user.getNickname().isBlank()
                || user.getNickname().equals(user.getUsername()))) {
            user.setNickname(applicantName);
        }
        if (trimOrNull(order.getPhone()) != null) {
            user.setPhone(order.getPhone().trim());
        }
        if (trimOrNull(order.getEmail()) != null) {
            user.setEmail(order.getEmail().trim());
        }
        user.setSchoolId(order.getSchoolId());
        user.setUpdateTime(now);
        userMapper.updateById(user);

        PiiCryptoService crypto = piiCryptoService != null ? piiCryptoService : PiiCryptoService.noKeyFallback();
        String plainIdCard = resolveStudentPlainIdCard(student, crypto);
        if (plainIdCard != null) {
            PiiCryptoService.ProtectedIdCard studentProtected =
                    crypto.protectIdCard(plainIdCard, PiiCryptoService.AAD_STUDENT);
            student.setIdCardNo(studentProtected.masked());
            student.setIdCardMasked(studentProtected.masked());
            if (studentProtected.cipher() != null) {
                student.setIdCardCipher(studentProtected.cipher());
                student.setIdCardHash(studentProtected.hash());
            }
        }

        boolean wasWithdrawn = student.getWithdrawStatus() != null || student.getWithdrawnAt() != null;
        student.setSchoolId(order.getSchoolId());
        student.setCoachId(resolvedCoachId);
        student.setEnrollDate(now.toLocalDate());
        student.setLearningStage(1);
        student.setWithdrawStatus(null);
        student.setWithdrawnAt(null);
        studentMapper.updateById(student);
        if (wasWithdrawn) {
            studentMapper.update(null, new LambdaUpdateWrapper<SysStudent>()
                    .eq(SysStudent::getId, student.getId())
                    .set(SysStudent::getWithdrawStatus, null)
                    .set(SysStudent::getWithdrawnAt, null));
        }

        BizEnrollment enrollment = new BizEnrollment();
        enrollment.setSchoolId(order.getSchoolId());
        String finalApplicantName = applicantName != null
                ? applicantName
                : (trimOrNull(user.getNickname()) != null ? user.getNickname().trim() : user.getUsername());
        enrollment.setApplicantName(finalApplicantName);
        enrollment.setPhone(order.getPhone());
        if (plainIdCard != null) {
            PiiCryptoService.ProtectedIdCard enrollProtected =
                    crypto.protectIdCard(plainIdCard, PiiCryptoService.AAD_ENROLLMENT);
            enrollment.setIdCard(enrollProtected.masked());
            enrollment.setIdCardMasked(enrollProtected.masked());
            enrollment.setIdCardCipher(enrollProtected.cipher());
            enrollment.setIdCardHash(enrollProtected.hash());
        } else {
            String masked = crypto.resolveMasked(student.getIdCardMasked(), student.getIdCardNo());
            enrollment.setIdCard(masked);
            enrollment.setIdCardMasked(masked);
            enrollment.setIdCardHash(student.getIdCardHash());
        }
        enrollment.setSource("付费选班报名");
        enrollment.setStatus("APPROVED");
        enrollment.setOrderId(order.getId());
        enrollment.setPackageName(order.getPackageName());
        enrollment.setRemark("付费选班报名自动建档（订单号：" + order.getOrderNo() + "）");
        enrollmentMapper.insert(enrollment);

        order.setStudentId(student.getId());
        order.setEnrollmentId(enrollment.getId());
        order.setAutoEnrolled(1);
        orderMapper.updateById(order);

        if (agreementMapper != null) {
            BizTrainingAgreement agr = order.getAgreementId() != null
                    ? agreementMapper.selectById(order.getAgreementId())
                    : agreementMapper.selectByOrderId(order.getId());
            if (agr != null) {
                agr.setEnrollmentId(enrollment.getId());
                agreementMapper.updateById(agr);
            }
        }

        if (resolvedCoachId != null && eventPublisher != null) {
            eventPublisher.publishEvent(new StudentCoachAssignedEvent(
                    order.getSchoolId(), resolvedCoachId, student.getId()));
        }

        if (withdrawalBillingHook != null) {
            withdrawalBillingHook.closeCompetingUnpaidOrders(order.getStudentUserId(), order.getId());
        } else {
            closeCompetingUnpaidOrdersFallback(order.getStudentUserId(), order.getId(), now);
        }
    }

    private void closeCompetingUnpaidOrdersFallback(Long studentUserId, Long excludeOrderId, LocalDateTime now) {
        long safeExclude = excludeOrderId != null ? excludeOrderId : -1L;
        List<BizTuitionOrder> others =
                orderMapper.selectOtherUnpaidOrdersByStudentForUpdate(studentUserId, safeExclude);
        if (others == null || others.isEmpty()) {
            return;
        }
        for (BizTuitionOrder other : others) {
            if (other != null) {
                closeOrderAndChildren(other, now);
            }
        }
    }

    private Long resolveCoachIdForOrder(BizTuitionOrder order) {
        if (coachMapper == null) {
            return order.getCoachId();
        }
        if (order.getCoachId() != null) {
            SysCoach c = coachMapper.selectById(order.getCoachId());
            if (c != null && Objects.equals(c.getSchoolId(), order.getSchoolId())) {
                return c.getId();
            }
        }
        List<SysCoach> schoolCoaches = coachMapper.selectList(new LambdaQueryWrapper<SysCoach>()
                .eq(SysCoach::getSchoolId, order.getSchoolId())
                .orderByAsc(SysCoach::getId));
        if (schoolCoaches == null || schoolCoaches.isEmpty()) {
            return null;
        }
        for (SysCoach c : schoolCoaches) {
            if (c == null) {
                continue;
            }
            if (c.getAuditStatus() != null && !"APPROVED".equalsIgnoreCase(c.getAuditStatus())) {
                continue;
            }
            if (c.getUserId() != null) {
                SysUser cu = userMapper.selectById(c.getUserId());
                if (cu != null && Integer.valueOf(0).equals(cu.getStatus())) {
                    continue;
                }
            }
            return c.getId();
        }
        return null;
    }

    private BigDecimal resolveInsurancePremiumForBill(
            BizTuitionOrder order,
            BizTuitionBill bill,
            BigDecimal billGrossAmount) {
        if (!Integer.valueOf(1).equals(order.getInsuranceSelected())) {
            return BigDecimal.ZERO;
        }
        int phaseNo = bill.getPhaseNo() == null ? 1 : bill.getPhaseNo();
        if (phaseNo != 1) {
            return BigDecimal.ZERO;
        }
        return resolveOrderInsurancePremiumYuan(order).min(billGrossAmount);
    }

    private BigDecimal resolveOrderInsurancePremiumYuan(BizTuitionOrder order) {
        int cents = 9900;
        if (packageMapper != null && order.getPackageId() != null) {
            BizTrainingPackage pkg = packageMapper.selectById(order.getPackageId());
            if (pkg != null && pkg.getInsurancePremiumCents() != null && pkg.getInsurancePremiumCents() >= 0) {
                cents = pkg.getInsurancePremiumCents();
            }
        }
        return BigDecimal.valueOf(cents).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    private void insertIncomeLedgerSafely(
            BizTuitionOrder order,
            BizTuitionBill bill,
            BizPaymentTransaction tx,
            BigDecimal grossAmount,
            BigDecimal insuranceFeeForThisBill,
            LocalDateTime now) {
        if (ledgerMapper.selectIncomeByPaymentTxId(tx.getId()) != null) {
            return;
        }
        BigDecimal insuranceDeduction = insuranceFeeForThisBill == null ? BigDecimal.ZERO : insuranceFeeForThisBill;
        BigDecimal tuitionGross = grossAmount.subtract(insuranceDeduction).max(BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP);
        if (tuitionGross.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        BigDecimal feeRate = order.getPlatformFeeRate() != null
                ? order.getPlatformFeeRate() : BigDecimal.ZERO;
        BigDecimal feeAmount = tuitionGross.multiply(feeRate).setScale(2, RoundingMode.HALF_UP);
        BigDecimal netAmount = tuitionGross.subtract(feeAmount);

        BizSchoolLedger entry = new BizSchoolLedger();
        entry.setLedgerNo(generateNo("LGR", now));
        entry.setSchoolId(order.getSchoolId());
        entry.setOrderId(order.getId());
        entry.setBillId(bill.getId());
        entry.setEntryType("TUITION_INCOME");
        entry.setRefTxId(tx.getId());
        entry.setGrossAmount(tuitionGross);
        entry.setPlatformFeeRate(feeRate);
        entry.setPlatformFeeAmount(feeAmount);
        entry.setSchoolNetAmount(netAmount);
        entry.setSettlementStatus("PENDING_SETTLEMENT");
        entry.setCreateTime(now);
        entry.setUpdateTime(now);
        try {
            ledgerMapper.insert(entry);
        } catch (DuplicateKeyException ignored) {
            // uk_ledger_entry_ref 幂等保护
        }
    }

    private static String detectAnomaly(BizTuitionOrder order, BizTuitionBill bill, SysStudent student) {
        if (isBillPaidOrAfter(bill.getStatus())) {
            return "DUPLICATE_PAID";
        }
        if ("CANCELLED".equals(order.getStatus())
                || "CLOSED".equals(order.getStatus())
                || "CLOSED".equals(bill.getStatus())) {
            return "CLOSED_ORDER_PAID";
        }
        if (student != null && student.getSchoolId() != null
                && !Objects.equals(student.getSchoolId(), order.getSchoolId())) {
            return "SCHOOL_CONFLICT";
        }
        return null;
    }

    private static String resolveAnomalyReason(String anomalyCode) {
        return switch (anomalyCode) {
            case "DUPLICATE_PAID" -> "系统拦截：同一期账单重复支付，自动转入待审原路退款";
            case "CLOSED_ORDER_PAID" -> "系统拦截：已关闭或取消的订单收到晚到支付，自动转入待审原路退款";
            case "SCHOOL_CONFLICT" -> "系统拦截：学员已报名其他驾校存在归属冲突，自动转入待审原路退款";
            default -> "系统拦截：异常支付自动转入待审退款";
        };
    }

    private void notifyAnomalyParticipants(BizTuitionOrder order, BizPaymentTransaction tx, String anomalyCode) {
        if (alertNotificationService == null) {
            return;
        }
        emitAlertSafely(
                order.getSchoolId(),
                order.getStudentUserId(),
                Roles.STUDENT,
                "BILLING_PAYMENT_ANOMALY",
                AlertNotificationService.SEVERITY_HIGH,
                "PAYMENT_TX",
                tx.getId(),
                order.getOrderNo(),
                "检测到异常支付并已自动发起退款保护",
                "订单 " + order.getOrderNo() + " 触发异常入账保护（" + anomalyCode + "），系统未重复扣减名额并已自动生成待审核退款申请。",
                "/app/billing",
                "PAY_ANOMALY_STU:" + tx.getId());

        List<SysUser> admins = userMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getRoleCode, Roles.ADMIN)
                .eq(SysUser::getStatus, 1));
        if (admins != null) {
            for (SysUser admin : admins) {
                if (admin != null && admin.getId() != null) {
                    emitAlertSafely(
                            order.getSchoolId(),
                            admin.getId(),
                            Roles.ADMIN,
                            "BILLING_PAYMENT_ANOMALY",
                            AlertNotificationService.SEVERITY_HIGH,
                            "PAYMENT_TX",
                            tx.getId(),
                            order.getOrderNo(),
                            "待处理异常支付转退款记录",
                            "交易 " + tx.getOutTradeNo() + " 触发 " + anomalyCode + " 拦截并生成待审退款单，请核对处理。",
                            "/app/billing",
                            "PAY_ANOMALY_ADM:" + tx.getId() + ":" + admin.getId());
                }
            }
        }
    }

    private void notifyNormalPayment(BizTuitionOrder order, BizTuitionBill bill, BigDecimal amount) {
        if (alertNotificationService == null) {
            return;
        }
        emitAlertSafely(
                order.getSchoolId(),
                order.getStudentUserId(),
                Roles.STUDENT,
                "BILLING_PAYMENT_SUCCESS",
                AlertNotificationService.SEVERITY_INFO,
                "TUITION_BILL",
                bill.getId(),
                order.getPackageName(),
                "学费支付成功",
                "订单 " + order.getOrderNo() + "（" + bill.getPhaseTitle() + " ¥" + amount.toPlainString() + "）已支付成功。",
                "/app/billing",
                "PAY_OK_STU:" + bill.getId());

        if (schoolMapper != null) {
            SysSchool school = schoolMapper.selectById(order.getSchoolId());
            if (school != null && school.getUserId() != null) {
                emitAlertSafely(
                        order.getSchoolId(),
                        school.getUserId(),
                        Roles.SCHOOL,
                        "BILLING_INCOME_RECORDED",
                        AlertNotificationService.SEVERITY_INFO,
                        "TUITION_ORDER",
                        order.getId(),
                        order.getPackageName(),
                        "收到学员学费入账",
                        "订单 " + order.getOrderNo() + " 已实收 ¥" + amount.toPlainString() + " 并计入本校待结算台账。",
                        "/app/billing",
                        "PAY_OK_SCH:" + bill.getId());
            }
        }
    }

    private void emitAlertSafely(
            Long schoolId,
            Long recipientUserId,
            String recipientRole,
            String ruleCode,
            String severity,
            String targetType,
            Long targetId,
            String targetName,
            String title,
            String content,
            String actionPath,
            String dedupKey) {
        if (alertNotificationService == null || recipientUserId == null) {
            return;
        }
        try {
            alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                    schoolId, recipientUserId, recipientRole, ruleCode, severity,
                    targetType, targetId, targetName, title, content, actionPath, dedupKey,
                    null, null, null, null, null));
        } catch (Throwable ex) {
            log.warn("payment_alert_emit_failed recipient={} rule={} err={}",
                    recipientUserId, ruleCode, ex.getClass().getSimpleName());
        }
    }

    private static boolean isBillPaidOrAfter(String status) {
        return "PAID".equals(status) || "PARTIAL_REFUNDED".equals(status) || "REFUNDED".equals(status);
    }

    private static String resolveStudentPlainIdCard(SysStudent st, PiiCryptoService crypto) {
        if (st == null) {
            return null;
        }
        if (st.getIdCardCipher() != null && !st.getIdCardCipher().isBlank() && crypto.isMasterKeyConfigured()) {
            try {
                return crypto.decryptIdCard(st.getIdCardCipher(), PiiCryptoService.AAD_STUDENT);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        String raw = st.getIdCardNo();
        if (raw != null && !raw.isBlank() && !PiiCryptoService.looksLikeMasked(raw)) {
            return raw.trim();
        }
        return null;
    }

    public static String resolveSafeReturnUrl(String requested, String fallback) {
        if (requested == null || requested.isBlank()) {
            return fallback;
        }
        String trimmed = requested.trim();
        if (trimmed.contains("\\") || trimmed.contains("\r") || trimmed.contains("\n")) {
            return fallback;
        }
        URI fbUri = parseHttpUriOrNull(fallback);
        if (trimmed.startsWith("/app/") && !trimmed.startsWith("//")) {
            if (fbUri != null) {
                String origin = fbUri.getScheme() + "://" + fbUri.getHost()
                        + (fbUri.getPort() != -1 ? ":" + fbUri.getPort() : "");
                return origin + trimmed;
            }
            return trimmed;
        }
        if (fbUri == null) {
            return fallback;
        }
        URI reqUri = parseHttpUriOrNull(trimmed);
        if (reqUri == null || reqUri.getRawUserInfo() != null) {
            return fallback;
        }
        if (!reqUri.getScheme().equalsIgnoreCase(fbUri.getScheme())) {
            return fallback;
        }
        if (!reqUri.getHost().equalsIgnoreCase(fbUri.getHost())) {
            return fallback;
        }
        if (effectivePort(reqUri) != effectivePort(fbUri)) {
            return fallback;
        }
        return trimmed;
    }

    private static URI parseHttpUriOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(raw.trim());
            String scheme = uri.getScheme();
            if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                return null;
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                return null;
            }
            return uri;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static int effectivePort(URI uri) {
        int port = uri.getPort();
        if (port != -1) {
            return port;
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static BigDecimal safeDecimal(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String trimOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }

    private static String trimToMax(String raw, int maxLen) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String generateNo(String prefix, LocalDateTime now) {
        int rand = ThreadLocalRandom.current().nextInt(100000, 1000000);
        return prefix + NO_TIME_FMT.format(now) + rand;
    }
}
