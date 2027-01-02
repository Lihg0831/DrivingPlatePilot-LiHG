package com.jiakao.ydt.billing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.dto.RefundCreateRequest;
import com.jiakao.ydt.billing.dto.RefundRequestVO;
import com.jiakao.ydt.billing.dto.RefundReviewRequest;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizRefundRequest;
import com.jiakao.ydt.billing.entity.BizSchoolLedger;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.event.TuitionOrderRefundedEvent;
import com.jiakao.ydt.billing.gateway.PaymentGateway;
import com.jiakao.ydt.billing.gateway.PaymentGatewayRouter;
import com.jiakao.ydt.billing.gateway.RefundExecCommand;
import com.jiakao.ydt.billing.gateway.RefundExecResult;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizRefundRequestMapper;
import com.jiakao.ydt.billing.mapper.BizSchoolLedgerMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 学费原路退款申请、驾校/管理员审核执行、失败重试与按订单费率封顶冲减台账服务（包 3 §4.4 / AC-S3-09）。
 *
 * <p>严格遵循规范加锁顺序：{@code biz_tuition_order -> biz_tuition_bill -> biz_refund_request}。</p>
 */
@Slf4j
@Service
public class RefundService {

    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter NO_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final BizRefundRequestMapper refundMapper;
    private final BizTuitionOrderMapper orderMapper;
    private final BizTuitionBillMapper billMapper;
    private final BizPaymentTransactionMapper txMapper;
    private final BizSchoolLedgerMapper ledgerMapper;
    private final PaymentGatewayRouter paymentGatewayRouter;
    private final SysSchoolMapper schoolMapper;
    private final SysUserMapper userMapper;
    private final AlertNotificationService alertNotificationService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    @Autowired
    public RefundService(
            BizRefundRequestMapper refundMapper,
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            BizPaymentTransactionMapper txMapper,
            BizSchoolLedgerMapper ledgerMapper,
            PaymentGatewayRouter paymentGatewayRouter,
            SysSchoolMapper schoolMapper,
            SysUserMapper userMapper,
            ObjectProvider<AlertNotificationService> alertNotificationServiceProvider,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider) {
        this(
                refundMapper,
                orderMapper,
                billMapper,
                txMapper,
                ledgerMapper,
                paymentGatewayRouter,
                schoolMapper,
                userMapper,
                alertNotificationServiceProvider != null ? alertNotificationServiceProvider.getIfAvailable() : null,
                eventPublisherProvider != null ? eventPublisherProvider.getIfAvailable() : null,
                Clock.system(SHANGHAI_ZONE));
    }

    public RefundService(
            BizRefundRequestMapper refundMapper,
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            BizPaymentTransactionMapper txMapper,
            BizSchoolLedgerMapper ledgerMapper,
            PaymentGatewayRouter paymentGatewayRouter,
            SysSchoolMapper schoolMapper,
            SysUserMapper userMapper,
            AlertNotificationService alertNotificationService,
            Clock clock) {
        this(refundMapper, orderMapper, billMapper, txMapper, ledgerMapper,
                paymentGatewayRouter, schoolMapper, userMapper, alertNotificationService, null, clock);
    }

    public RefundService(
            BizRefundRequestMapper refundMapper,
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            BizPaymentTransactionMapper txMapper,
            BizSchoolLedgerMapper ledgerMapper,
            PaymentGatewayRouter paymentGatewayRouter,
            SysSchoolMapper schoolMapper,
            SysUserMapper userMapper,
            AlertNotificationService alertNotificationService,
            ApplicationEventPublisher eventPublisher,
            Clock clock) {
        this.refundMapper = Objects.requireNonNull(refundMapper, "refundMapper");
        this.orderMapper = Objects.requireNonNull(orderMapper, "orderMapper");
        this.billMapper = Objects.requireNonNull(billMapper, "billMapper");
        this.txMapper = Objects.requireNonNull(txMapper, "txMapper");
        this.ledgerMapper = Objects.requireNonNull(ledgerMapper, "ledgerMapper");
        this.paymentGatewayRouter = Objects.requireNonNull(paymentGatewayRouter, "paymentGatewayRouter");
        this.schoolMapper = schoolMapper;
        this.userMapper = userMapper;
        this.alertNotificationService = alertNotificationService;
        this.eventPublisher = eventPublisher;
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    @AuditLog(
            module = "BILLING",
            action = "REFUND_CREATE",
            resourceType = "REFUND_REQUEST",
            resourceIdSpel = "#result?.id",
            summarySpel = "'学员申请账单退款 billId=' + (#req != null ? #req.billId : '')")
    @Transactional(rollbackFor = Exception.class)
    public RefundRequestVO createRefund(SecurityUser su, RefundCreateRequest req) {
        if (su == null || !Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员本人可提交退款申请");
        }
        if (req == null || req.getBillId() == null || req.getBillId() <= 0) {
            throw new BusinessException(400, "请选择需要退款的账单");
        }
        String reason = sanitizeText(req.getReason(), 512);
        if (reason == null || reason.length() < 2) {
            throw new BusinessException(400, "请填写至少 2 字的退款原因");
        }

        BizTuitionBill billRef = billMapper.selectById(req.getBillId());
        if (billRef == null) {
            throw new BusinessException(404, "学费账单不存在");
        }

        // Canonical lock order: order -> bill
        BizTuitionOrder order = orderMapper.selectByIdForUpdate(billRef.getOrderId());
        if (order == null) {
            throw new BusinessException(404, "关联学费订单不存在");
        }
        BizTuitionBill bill = billMapper.selectByIdForUpdate(req.getBillId());
        if (bill == null) {
            throw new BusinessException(404, "学费账单不存在");
        }

        if (!Objects.equals(bill.getStudentUserId(), su.getId())
                || !Objects.equals(order.getStudentUserId(), su.getId())) {
            throw new BusinessException(403, "无权为他人账单申请退款");
        }
        if (!"PAID".equals(bill.getStatus()) && !"PARTIAL_REFUNDED".equals(bill.getStatus())) {
            throw new BusinessException(400, "仅已支付或部分退款的账单支持申请退款");
        }
        if (refundMapper.countInFlightByBillId(bill.getId()) > 0) {
            throw new BusinessException(400, "该期账单已有处理中的退款申请，请勿重复提交");
        }

        BigDecimal refundable = safeDecimal(bill.getPaidAmount()).subtract(safeDecimal(bill.getRefundedAmount()));
        if (refundable.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(400, "该期账单已无剩余可退金额");
        }

        BigDecimal requestedAmount;
        if (req.getRefundAmount() == null) {
            requestedAmount = refundable.setScale(2, RoundingMode.HALF_UP);
        } else {
            requestedAmount = req.getRefundAmount().setScale(2, RoundingMode.HALF_UP);
            if (requestedAmount.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException(400, "退款金额必须大于 0");
            }
            if (requestedAmount.compareTo(refundable) > 0) {
                throw new BusinessException(400, "退款金额不能超过该期账单剩余可退金额 ¥" + refundable.toPlainString());
            }
        }

        BizPaymentTransaction successTx = txMapper.selectLatestSuccessByBillId(bill.getId());
        if (successTx == null) {
            throw new BusinessException(400, "未找到该账单的成功支付流水，请联系平台核查");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        BizRefundRequest entity = new BizRefundRequest();
        entity.setRefundNo(generateNo("RF", now));
        entity.setOrderId(order.getId());
        entity.setBillId(bill.getId());
        entity.setPaymentTxId(successTx.getId());
        entity.setSchoolId(order.getSchoolId());
        entity.setStudentUserId(su.getId());
        entity.setRefundAmount(requestedAmount);
        entity.setReason(reason);
        entity.setStatus("PENDING");
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        refundMapper.insert(entity);

        notifySchoolRefundSubmitted(order, entity);
        return enrichSingle(entity);
    }

    public Page<RefundRequestVO> listRefunds(
            SecurityUser su, String status, Long schoolId, long current, long size) {
        if (su == null) {
            throw new BusinessException(401, "请先登录");
        }
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.max(1L, Math.min(100L, size));

        LambdaQueryWrapper<BizRefundRequest> q = new LambdaQueryWrapper<>();
        String role = su.getRoleCode();
        if (Roles.STUDENT.equals(role)) {
            q.eq(BizRefundRequest::getStudentUserId, su.getId());
        } else if (Roles.SCHOOL.equals(role)) {
            if (su.getSchoolId() == null) {
                throw new BusinessException(403, "驾校账号未绑定组织范围");
            }
            q.eq(BizRefundRequest::getSchoolId, su.getSchoolId());
        } else if (Roles.ADMIN.equals(role)) {
            if (schoolId != null && schoolId > 0) {
                q.eq(BizRefundRequest::getSchoolId, schoolId);
            }
        } else {
            throw new BusinessException(403, "无权查看退款记录");
        }

        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status.trim())) {
            q.eq(BizRefundRequest::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        q.orderByDesc(BizRefundRequest::getCreateTime).orderByDesc(BizRefundRequest::getId);

        Page<BizRefundRequest> rawPage = refundMapper.selectPage(new Page<>(safeCurrent, safeSize), q);
        List<BizRefundRequest> records = rawPage == null || rawPage.getRecords() == null
                ? List.of() : rawPage.getRecords();
        Page<RefundRequestVO> out = new Page<>(
                rawPage == null ? safeCurrent : rawPage.getCurrent(),
                rawPage == null ? safeSize : rawPage.getSize(),
                rawPage == null ? 0L : rawPage.getTotal());
        out.setRecords(enrichList(records));
        return out;
    }

    @AuditLog(
            module = "BILLING",
            action = "REFUND_REVIEW",
            resourceType = "REFUND_REQUEST",
            resourceIdSpel = "#refundId",
            summarySpel = "'审核退款申请 #' + #refundId + ' decision=' + (#req != null ? #req.decision : '')")
    @Transactional(rollbackFor = Exception.class)
    public RefundRequestVO reviewRefund(SecurityUser su, Long refundId, RefundReviewRequest req) {
        assertReviewerPermission(su);
        if (refundId == null || refundId <= 0 || req == null) {
            throw new BusinessException(400, "审核参数不完整");
        }
        String decision = normalizeDecision(req.getDecision());
        BizRefundRequest ref = refundMapper.selectById(refundId);
        if (ref == null) {
            throw new BusinessException(404, "退款申请不存在");
        }

        // Canonical lock order: order -> bill -> refund
        BizTuitionOrder order = orderMapper.selectByIdForUpdate(ref.getOrderId());
        BizTuitionBill bill = billMapper.selectByIdForUpdate(ref.getBillId());
        BizRefundRequest refund = refundMapper.selectByIdForUpdate(refundId);
        if (order == null || bill == null || refund == null) {
            throw new BusinessException(404, "退款关联数据不存在");
        }

        assertSchoolScope(su, refund.getSchoolId());
        if (!"PENDING".equals(refund.getStatus())) {
            throw new BusinessException(400, "仅待审核状态的退款申请可执行审核");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        String remark = sanitizeText(req.getReviewRemark(), 255);

        if ("REJECT".equals(decision)) {
            refund.setStatus("REJECTED");
            refund.setReviewerUserId(su.getId());
            refund.setReviewRemark(remark);
            refund.setReviewedAt(now);
            refund.setUpdateTime(now);
            refundMapper.updateById(refund);
            notifyStudentRefundResult(refund, order, false);
            return enrichSingle(refund);
        }

        refund.setReviewerUserId(su.getId());
        refund.setReviewRemark(remark);
        refund.setReviewedAt(now);
        refund.setStatus("REFUNDING");
        refund.setUpdateTime(now);
        refundMapper.updateById(refund);

        executeGatewayRefundAndSettle(order, bill, refund, now);
        return enrichSingle(refund);
    }

    @AuditLog(
            module = "BILLING",
            action = "REFUND_RETRY",
            resourceType = "REFUND_REQUEST",
            resourceIdSpel = "#refundId",
            summarySpel = "'重试失败退款 #' + #refundId")
    @Transactional(rollbackFor = Exception.class)
    public RefundRequestVO retryRefund(SecurityUser su, Long refundId) {
        assertReviewerPermission(su);
        if (refundId == null || refundId <= 0) {
            throw new BusinessException(400, "退款单编号无效");
        }
        BizRefundRequest ref = refundMapper.selectById(refundId);
        if (ref == null) {
            throw new BusinessException(404, "退款申请不存在");
        }

        // Canonical lock order: order -> bill -> refund
        BizTuitionOrder order = orderMapper.selectByIdForUpdate(ref.getOrderId());
        BizTuitionBill bill = billMapper.selectByIdForUpdate(ref.getBillId());
        BizRefundRequest refund = refundMapper.selectByIdForUpdate(refundId);
        if (order == null || bill == null || refund == null) {
            throw new BusinessException(404, "退款关联数据不存在");
        }

        assertSchoolScope(su, refund.getSchoolId());
        if (!"FAILED".equals(refund.getStatus())) {
            throw new BusinessException(400, "仅退款失败状态的记录支持重试");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        refund.setStatus("REFUNDING");
        refund.setUpdateTime(now);
        refundMapper.updateById(refund);

        executeGatewayRefundAndSettle(order, bill, refund, now);
        return enrichSingle(refund);
    }

    @AuditLog(
            module = "BILLING",
            action = "REFUND_CANCEL",
            resourceType = "REFUND_REQUEST",
            resourceIdSpel = "#refundId",
            summarySpel = "'学员撤销退款申请 #' + #refundId")
    @Transactional(rollbackFor = Exception.class)
    public RefundRequestVO cancelRefund(SecurityUser su, Long refundId) {
        if (su == null || !Roles.STUDENT.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅学员本人可撤销退款申请");
        }
        if (refundId == null || refundId <= 0) {
            throw new BusinessException(400, "退款单编号无效");
        }
        BizRefundRequest ref = refundMapper.selectById(refundId);
        if (ref == null) {
            throw new BusinessException(404, "退款申请不存在");
        }

        // Canonical lock order: order -> bill -> refund
        orderMapper.selectByIdForUpdate(ref.getOrderId());
        billMapper.selectByIdForUpdate(ref.getBillId());
        BizRefundRequest refund = refundMapper.selectByIdForUpdate(refundId);
        if (refund == null) {
            throw new BusinessException(404, "退款申请不存在");
        }
        if (!Objects.equals(refund.getStudentUserId(), su.getId())) {
            throw new BusinessException(403, "仅可撤销本人提交的退款申请");
        }
        if (!"PENDING".equals(refund.getStatus())) {
            throw new BusinessException(400, "仅待审核的退款申请支持撤销");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        refund.setStatus("CANCELLED");
        refund.setUpdateTime(now);
        refundMapper.updateById(refund);
        return enrichSingle(refund);
    }

    private void executeGatewayRefundAndSettle(
            BizTuitionOrder order,
            BizTuitionBill bill,
            BizRefundRequest refund,
            LocalDateTime now) {
        BizPaymentTransaction tx = txMapper.selectByIdForUpdate(refund.getPaymentTxId());
        if (tx == null) {
            throw new BusinessException(404, "关联支付流水不存在");
        }

        boolean isAnomalyTx = isAnomalyTx(tx);
        if (!isAnomalyTx) {
            BigDecimal refundable = safeDecimal(bill.getPaidAmount()).subtract(safeDecimal(bill.getRefundedAmount()));
            if (refundable.compareTo(refund.getRefundAmount()) < 0) {
                throw new BusinessException(400, "账单剩余可退余额不足，无法执行退款");
            }
        } else if (safeDecimal(tx.getAmount()).compareTo(refund.getRefundAmount()) < 0) {
            throw new BusinessException(400, "异常交易实付金额不足，无法执行退款");
        }

        PaymentGateway gateway = paymentGatewayRouter.resolveForExistingProvider(tx.getProvider());
        RefundExecResult execRes = gateway.refund(new RefundExecCommand(
                tx.getOutTradeNo(),
                tx.getGatewayTradeNo(),
                refund.getRefundNo(),
                refund.getRefundAmount(),
                refund.getReason()));

        if (execRes != null && execRes.success()) {
            refund.setStatus("REFUNDED");
            refund.setGatewayRefundNo(trimToMax(execRes.gatewayRefundNo(), 64));
            refund.setRefundedAt(now);
            refund.setFailureReason(null);
            refund.setUpdateTime(now);
            refundMapper.updateById(refund);

            if (!isAnomalyTx) {
                BigDecimal newBillRefunded = safeDecimal(bill.getRefundedAmount())
                        .add(refund.getRefundAmount()).setScale(2, RoundingMode.HALF_UP);
                bill.setRefundedAmount(newBillRefunded);
                bill.setStatus(newBillRefunded.compareTo(safeDecimal(bill.getPaidAmount())) >= 0
                        ? "REFUNDED" : "PARTIAL_REFUNDED");
                bill.setUpdateTime(now);
                billMapper.updateById(bill);

                BigDecimal newOrderRefunded = safeDecimal(order.getRefundedAmount())
                        .add(refund.getRefundAmount()).setScale(2, RoundingMode.HALF_UP);
                order.setRefundedAmount(newOrderRefunded);
                BigDecimal orderPaid = safeDecimal(order.getPaidAmount());
                if (orderPaid.compareTo(BigDecimal.ZERO) > 0 && newOrderRefunded.compareTo(orderPaid) >= 0) {
                    order.setStatus("REFUNDED");
                } else {
                    order.setStatus("PARTIAL_REFUNDED");
                }
                order.setUpdateTime(now);
                orderMapper.updateById(order);

                insertRefundDeductLedgerSafely(order, bill, tx, refund, now);

                if ("REFUNDED".equals(order.getStatus()) && eventPublisher != null) {
                    eventPublisher.publishEvent(new TuitionOrderRefundedEvent(
                            order.getId(),
                            order.getOrderNo(),
                            order.getStudentUserId(),
                            true,
                            now));
                }
            }
            notifyStudentRefundResult(refund, order, true);
        } else {
            String errMsg = execRes != null ? execRes.errorMessage() : "网关退款返回空响应";
            refund.setStatus("FAILED");
            refund.setFailureReason(trimToMax(errMsg, 255));
            refund.setUpdateTime(now);
            refundMapper.updateById(refund);
            log.warn("gateway_refund_failed refundNo={} reason={}", refund.getRefundNo(), refund.getFailureReason());
        }
    }

    /**
     * 写入负向退款冲减台账，严格沿用订单 {@code platform_fee_rate} 按比例计算并封顶截断，
     * 确保累计退还手续费永远不超过原始 {@code TUITION_INCOME.platformFeeAmount}。
     */
    private void insertRefundDeductLedgerSafely(
            BizTuitionOrder order,
            BizTuitionBill bill,
            BizPaymentTransaction tx,
            BizRefundRequest refund,
            LocalDateTime now) {
        BigDecimal grossRefund = refund.getRefundAmount().setScale(2, RoundingMode.HALF_UP);
        BigDecimal feeRate = order.getPlatformFeeRate() != null ? order.getPlatformFeeRate() : BigDecimal.ZERO;

        BizSchoolLedger incomeEntry = ledgerMapper.selectIncomeByPaymentTxId(tx.getId());
        BigDecimal grossCap = (incomeEntry != null && incomeEntry.getGrossAmount() != null)
                ? incomeEntry.getGrossAmount().abs() : grossRefund;
        BigDecimal effectiveGrossRefund = grossRefund.min(grossCap);
        BigDecimal proportionalFee = effectiveGrossRefund.multiply(feeRate).setScale(2, RoundingMode.HALF_UP);
        BigDecimal origFee = (incomeEntry != null && incomeEntry.getPlatformFeeAmount() != null)
                ? incomeEntry.getPlatformFeeAmount().abs() : BigDecimal.ZERO;
        BigDecimal alreadyRefundedFee = safeDecimal(ledgerMapper.sumRefundedFeeByBillId(bill.getId())).abs();
        BigDecimal remainingFeeCap = origFee.subtract(alreadyRefundedFee).max(BigDecimal.ZERO);
        BigDecimal deductFee = proportionalFee.min(remainingFeeCap);
        BigDecimal netDeduct = effectiveGrossRefund.subtract(deductFee);

        BizSchoolLedger deduct = new BizSchoolLedger();
        deduct.setLedgerNo(generateNo("LGR", now));
        deduct.setSchoolId(order.getSchoolId());
        deduct.setOrderId(order.getId());
        deduct.setBillId(bill.getId());
        deduct.setEntryType("REFUND_DEDUCT");
        deduct.setRefTxId(refund.getId());
        deduct.setGrossAmount(effectiveGrossRefund.negate());
        deduct.setPlatformFeeRate(feeRate);
        deduct.setPlatformFeeAmount(deductFee.negate());
        deduct.setSchoolNetAmount(netDeduct.negate());
        deduct.setSettlementStatus("PENDING_SETTLEMENT");
        deduct.setCreateTime(now);
        deduct.setUpdateTime(now);
        try {
            ledgerMapper.insert(deduct);
        } catch (DuplicateKeyException ignored) {
            // uk_ledger_entry_ref 幂等保护
        }
    }

    private RefundRequestVO enrichSingle(BizRefundRequest r) {
        List<RefundRequestVO> list = enrichList(List.of(r));
        return list.isEmpty() ? RefundRequestVO.from(r) : list.get(0);
    }

    private List<RefundRequestVO> enrichList(List<BizRefundRequest> records) {
        if (records == null || records.isEmpty()) {
            return List.of();
        }
        Set<Long> orderIds = new LinkedHashSet<>();
        Set<Long> billIds = new LinkedHashSet<>();
        Set<Long> txIds = new LinkedHashSet<>();
        Set<Long> schoolIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        for (BizRefundRequest r : records) {
            if (r.getOrderId() != null) orderIds.add(r.getOrderId());
            if (r.getBillId() != null) billIds.add(r.getBillId());
            if (r.getPaymentTxId() != null) txIds.add(r.getPaymentTxId());
            if (r.getSchoolId() != null) schoolIds.add(r.getSchoolId());
            if (r.getStudentUserId() != null) userIds.add(r.getStudentUserId());
            if (r.getReviewerUserId() != null) userIds.add(r.getReviewerUserId());
        }

        Map<Long, BizTuitionOrder> orders = new HashMap<>();
        if (!orderIds.isEmpty()) {
            List<BizTuitionOrder> list = orderMapper.selectBatchIds(orderIds);
            if (list != null) list.forEach(o -> { if (o != null && o.getId() != null) orders.put(o.getId(), o); });
        }
        Map<Long, BizTuitionBill> bills = new HashMap<>();
        if (!billIds.isEmpty()) {
            List<BizTuitionBill> list = billMapper.selectBatchIds(billIds);
            if (list != null) list.forEach(b -> { if (b != null && b.getId() != null) bills.put(b.getId(), b); });
        }
        Map<Long, BizPaymentTransaction> txs = new HashMap<>();
        if (!txIds.isEmpty()) {
            List<BizPaymentTransaction> list = txMapper.selectBatchIds(txIds);
            if (list != null) list.forEach(t -> { if (t != null && t.getId() != null) txs.put(t.getId(), t); });
        }
        Map<Long, String> schoolNames = new HashMap<>();
        if (schoolMapper != null && !schoolIds.isEmpty()) {
            List<SysSchool> list = schoolMapper.selectBatchIds(schoolIds);
            if (list != null) {
                for (SysSchool s : list) {
                    if (s != null && s.getId() != null) {
                        schoolNames.put(s.getId(),
                                s.getShortName() != null && !s.getShortName().isBlank() ? s.getShortName().trim() : s.getName());
                    }
                }
            }
        }
        Map<Long, String> userNames = new HashMap<>();
        if (userMapper != null && !userIds.isEmpty()) {
            List<SysUser> list = userMapper.selectBatchIds(userIds);
            if (list != null) {
                for (SysUser u : list) {
                    if (u != null && u.getId() != null) {
                        String label = (u.getNickname() != null && !u.getNickname().isBlank())
                                ? u.getNickname().trim() : u.getUsername();
                        userNames.put(u.getId(), label);
                    }
                }
            }
        }

        return records.stream().map(r -> {
            RefundRequestVO vo = RefundRequestVO.from(r);
            BizTuitionOrder o = orders.get(r.getOrderId());
            if (o != null) {
                vo.setOrderNo(o.getOrderNo());
                vo.setPackageName(o.getPackageName());
            }
            BizTuitionBill b = bills.get(r.getBillId());
            if (b != null) {
                vo.setBillNo(b.getBillNo());
                vo.setPhaseNo(b.getPhaseNo());
                vo.setPhaseTitle(b.getPhaseTitle());
            }
            BizPaymentTransaction t = txs.get(r.getPaymentTxId());
            if (t != null) {
                vo.setOutTradeNo(t.getOutTradeNo());
            }
            vo.setSchoolName(schoolNames.get(r.getSchoolId()));
            vo.setStudentName(userNames.get(r.getStudentUserId()));
            if (r.getReviewerUserId() != null) {
                vo.setReviewerName(userNames.get(r.getReviewerUserId()));
            }
            return vo;
        }).toList();
    }

    private void notifySchoolRefundSubmitted(BizTuitionOrder order, BizRefundRequest refund) {
        if (alertNotificationService == null || schoolMapper == null) {
            return;
        }
        SysSchool school = schoolMapper.selectById(order.getSchoolId());
        if (school != null && school.getUserId() != null) {
            emitAlertSafely(
                    order.getSchoolId(),
                    school.getUserId(),
                    Roles.SCHOOL,
                    "BILLING_REFUND_SUBMITTED",
                    AlertNotificationService.SEVERITY_MEDIUM,
                    "REFUND_REQUEST",
                    refund.getId(),
                    order.getOrderNo(),
                    "收到新的学员学费退款申请",
                    "订单 " + order.getOrderNo() + " 提交了 ¥" + refund.getRefundAmount().toPlainString() + " 退款申请，请及时审核。",
                    "/app/billing",
                    "REFUND_SUBMIT:" + refund.getId());
        }
    }

    private void notifyStudentRefundResult(BizRefundRequest refund, BizTuitionOrder order, boolean approved) {
        if (alertNotificationService == null) {
            return;
        }
        emitAlertSafely(
                refund.getSchoolId(),
                refund.getStudentUserId(),
                Roles.STUDENT,
                approved ? "BILLING_REFUND_SUCCEEDED" : "BILLING_REFUND_REJECTED",
                AlertNotificationService.SEVERITY_INFO,
                "REFUND_REQUEST",
                refund.getId(),
                order.getOrderNo(),
                approved ? "您的学费退款已原路退回" : "您的学费退款申请未通过审核",
                approved
                        ? "订单 " + order.getOrderNo() + " 退款 ¥" + refund.getRefundAmount().toPlainString() + " 已通过原支付渠道退回。"
                        : ("审核说明：" + (refund.getReviewRemark() != null ? refund.getReviewRemark() : "请联系驾校确认")),
                "/app/billing",
                "REFUND_RES:" + refund.getId() + ":" + refund.getStatus());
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
            log.warn("refund_alert_emit_failed recipient={} err={}", recipientUserId, ex.getClass().getSimpleName());
        }
    }

    private static void assertReviewerPermission(SecurityUser su) {
        if (su == null || (!Roles.SCHOOL.equals(su.getRoleCode()) && !Roles.ADMIN.equals(su.getRoleCode()))) {
            throw new BusinessException(403, "仅驾校或平台管理员可审核或重试退款");
        }
    }

    private static void assertSchoolScope(SecurityUser su, Long targetSchoolId) {
        if (Roles.SCHOOL.equals(su.getRoleCode())
                && (su.getSchoolId() == null || !Objects.equals(su.getSchoolId(), targetSchoolId))) {
            throw new BusinessException(403, "无权操作其他驾校的退款申请");
        }
    }

    private static boolean isAnomalyTx(BizPaymentTransaction tx) {
        String r = tx.getReconcileStatus();
        return "DUPLICATE_PAID".equals(r) || "CLOSED_ORDER_PAID".equals(r) || "SCHOOL_CONFLICT".equals(r);
    }

    private static String normalizeDecision(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "请选择审核结论（APPROVE 或 REJECT）");
        }
        String u = raw.trim().toUpperCase(Locale.ROOT);
        if ("APPROVE".equals(u) || "APPROVED".equals(u)) {
            return "APPROVE";
        }
        if ("REJECT".equals(u) || "REJECTED".equals(u)) {
            return "REJECT";
        }
        throw new BusinessException(400, "不支持的审核结论：" + raw);
    }

    private static BigDecimal safeDecimal(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String sanitizeText(String raw, int maxLen) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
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
