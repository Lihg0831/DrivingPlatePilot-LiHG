package com.jiakao.ydt.billing.dto;

import lombok.Data;

@Data
public class PaymentLaunchRequest {
    /** PC_PAGE | WAP_H5（默认 PC_PAGE） */
    private String channel;
    /** 可选回跳地址（仅允许站内安全路径或与配置一致的来源） */
    private String returnUrl;
}
