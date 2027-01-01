package com.jiakao.ydt.service;

/**
 * 学籍异动与门户报名对学费订单/账单的联动扩展点（包 3 解耦接口）。
 */
public interface StudentWithdrawalBillingHook {

    /**
     * 学员退学审批通过后：关闭未支付订单与账单，并为尚有可退余额的已付账单自动生成待审退款申请。
     */
    void onStudentWithdrawn(Long studentUserId, Long schoolId, Long transferRequestId);

    /**
     * 学员完成报名建档（付费自动建档或免费门户报名）后：关闭同账号其余未支付的 PENDING_PAY 订单及未付账单。
     */
    void closeCompetingUnpaidOrders(Long studentUserId, Long excludeOrderId);
}
