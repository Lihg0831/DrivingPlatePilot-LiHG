package com.jiakao.ydt.billing.service;

import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizRefundRequest;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizRefundRequestMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.service.StudentWithdrawalBillingHook;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 包 2 退学审批通过与门户报名对学费订单/账单/退款的联动实现（包 3 §4.4 / AC-S3-09）。
 * 严格遵守 canonical lock order: biz_tuition_order -> biz_tuition_bill -> biz_payment_transaction / biz_refund_request。
 */
@Slf4j
@Service
public class WithdrawalBillingHookImpl implements StudentWithdrawalBillingHook {

    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter NO_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final BizTuitionOrderMapper orderMapper;
    private final BizTuitionBillMapper billMapper;
    private final BizPaymentTransactionMapper txMapper;
    private final BizRefundRequestMapper refundMapper;
    private final AlertNotificationService alertNotificationService;
    private final Clock clock;

    @Autowired
    public WithdrawalBillingHookImpl(
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            BizPaymentTransactionMapper txMapper,
            BizRefundRequestMapper refundMapper,
            ObjectProvider<AlertNotificationService> alertNotificationServiceProvider) {
        this(
                orderMapper,
                billMapper,
                txMapper,
                refundMapper,
                alertNotificationServiceProvider != null ? alertNotificationServiceProvider.getIfAvailable() : null,
                Clock.system(SHANGHAI_ZONE));
    }

    public WithdrawalBillingHookImpl(
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            BizPaymentTransactionMapper txMapper,
            BizRefundRequestMapper refundMapper,
            AlertNotificationService alertNotificationService,
            Clock clock) {
        this.orderMapper = Objects.requireNonNull(orderMapper, "orderMapper");
        this.billMapper = Objects.requireNonNull(billMapper, "billMapper");
        this.txMapper = Objects.requireNonNull(txMapper, "txMapper");
        this.refundMapper = Objects.requireNonNull(refundMapper, "refundMapper");
        this.alertNotificationService = alertNotificationService;
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void onStudentWithdrawn(Long studentUserId, Long schoolId, Long transferRequestId) {
        if (studentUserId == null || schoolId == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<BizTuitionOrder> activeOrders =
                orderMapper.selectActiveOrdersByStudentSchoolForUpdate(studentUserId, schoolId);
        if (activeOrders == null || activeOrders.isEmpty()) {
            return;
        }

        int createdRefundCount = 0;
        BigDecimal totalRefundAmount = BigDecimal.ZERO;

        for (BizTuitionOrder order : activeOrders) {
            if (order == null || order.getId() == null) {
                continue;
            }
            List<BizTuitionBill> bills = billMapper.selectByOrderIdForUpdate(order.getId());
            List<BizPaymentTransaction> openTxs = txMapper.selectOpenByOrderIdForUpdate(order.getId());
            if (openTxs != null) {
                for (BizPaymentTransaction tx : openTxs) {
                    if (tx != null && ("INIT".equals(tx.getStatus()) || "WAIT_BUYER_PAY".equals(tx.getStatus()))) {
                        tx.setStatus("CLOSED");
                        tx.setUpdateTime(now);
                        txMapper.updateById(tx);
                    }
                }
            }

            if (bills != null) {
                for (BizTuitionBill bill : bills) {
                    if (bill == null) {
                        continue;
                    }
                    String billStatus = bill.getStatus();
                    if ("UNPAID".equals(billStatus) || "PAYING".equals(billStatus)) {
                        bill.setStatus("CLOSED");
                        bill.setUpdateTime(now);
                        billMapper.updateById(bill);
                    } else if ("PAID".equals(billStatus) || "PARTIAL_REFUNDED".equals(billStatus)) {
                        BigDecimal paid = safeDecimal(bill.getPaidAmount());
                        BigDecimal refunded = safeDecimal(bill.getRefundedAmount());
                        BigDecimal refundable = paid.subtract(refunded);
                        if (refundable.compareTo(BigDecimal.ZERO) > 0
                                && refundMapper.countInFlightByBillId(bill.getId()) == 0) {
                            BizPaymentTransaction successTx = txMapper.selectLatestSuccessByBillId(bill.getId());
                            if (successTx != null) {
                                BizRefundRequest req = new BizRefundRequest();
                                req.setRefundNo(generateNo("RF", now));
                                req.setOrderId(order.getId());
                                req.setBillId(bill.getId());
                                req.setPaymentTxId(successTx.getId());
                                req.setSchoolId(order.getSchoolId());
                                req.setStudentUserId(order.getStudentUserId());
                                req.setTransferRequestId(transferRequestId);
                                req.setRefundAmount(refundable);
                                req.setReason("学员退学审批通过自动发起剩余学费退款申请");
                                req.setStatus("PENDING");
                                req.setCreateTime(now);
                                req.setUpdateTime(now);
                                refundMapper.insert(req);
                                createdRefundCount++;
                                totalRefundAmount = totalRefundAmount.add(refundable);
                            }
                        }
                    }
                }
            }

            if ("PENDING_PAY".equals(order.getStatus())) {
                order.setStatus("CLOSED");
                order.setUpdateTime(now);
                orderMapper.updateById(order);
            }
            // PARTIAL_PAID / PAID / PARTIAL_REFUNDED 订单保持原状态直至退款审核执行完成
        }

        if (createdRefundCount > 0 && alertNotificationService != null) {
            try {
                alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                        schoolId,
                        studentUserId,
                        Roles.STUDENT,
                        "WITHDRAWAL_REFUND_CREATED",
                        AlertNotificationService.SEVERITY_INFO,
                        "REFUND_REQUEST",
                        transferRequestId,
                        "退学退费",
                        "退学退费申请已自动生成",
                        "您的退学审批已通过，系统已关闭未付账单并为已付余额（共 ¥" + totalRefundAmount.toPlainString()
                                + "，合计 " + createdRefundCount + " 笔）自动生成待审核退款申请。",
                        "/app/billing",
                        "WITHDRAW_REFUND_STU:" + transferRequestId,
                        null, null, null, null, null));
            } catch (Throwable ex) {
                log.warn("withdrawal_refund_alert_failed studentUserId={} transferId={} err={}",
                        studentUserId, transferRequestId, ex.getClass().getSimpleName());
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void closeCompetingUnpaidOrders(Long studentUserId, Long excludeOrderId) {
        if (studentUserId == null) {
            return;
        }
        long safeExclude = excludeOrderId != null ? excludeOrderId : -1L;
        LocalDateTime now = LocalDateTime.now(clock);
        List<BizTuitionOrder> others =
                orderMapper.selectOtherUnpaidOrdersByStudentForUpdate(studentUserId, safeExclude);
        if (others == null || others.isEmpty()) {
            return;
        }
        for (BizTuitionOrder other : others) {
            if (other == null || other.getId() == null) {
                continue;
            }
            List<BizTuitionBill> bills = billMapper.selectByOrderIdForUpdate(other.getId());
            if (bills != null) {
                for (BizTuitionBill b : bills) {
                    if (b != null && ("UNPAID".equals(b.getStatus()) || "PAYING".equals(b.getStatus()))) {
                        b.setStatus("CLOSED");
                        b.setUpdateTime(now);
                        billMapper.updateById(b);
                    }
                }
            }
            List<BizPaymentTransaction> openTxs = txMapper.selectOpenByOrderIdForUpdate(other.getId());
            if (openTxs != null) {
                for (BizPaymentTransaction t : openTxs) {
                    if (t != null && ("INIT".equals(t.getStatus()) || "WAIT_BUYER_PAY".equals(t.getStatus()))) {
                        t.setStatus("CLOSED");
                        t.setUpdateTime(now);
                        txMapper.updateById(t);
                    }
                }
            }
            other.setStatus("CLOSED");
            other.setUpdateTime(now);
            orderMapper.updateById(other);
        }
    }

    private static BigDecimal safeDecimal(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String generateNo(String prefix, LocalDateTime now) {
        int rand = ThreadLocalRandom.current().nextInt(100000, 1000000);
        return prefix + NO_TIME_FMT.format(now) + rand;
    }
}
