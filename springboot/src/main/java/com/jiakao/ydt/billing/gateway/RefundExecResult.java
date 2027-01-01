package com.jiakao.ydt.billing.gateway;

public record RefundExecResult(
        boolean success,
        String gatewayRefundNo,
        String fundChange,
        String errorMessage
) {
}
