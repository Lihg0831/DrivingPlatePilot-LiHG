package com.jiakao.ydt.insurance.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class InsurancePolicyCreateRequest {
    /** ALL / SUBJECT1 / SUBJECT2 / SUBJECT3 / SUBJECT4 */
    private String subject;

    /** 关联约考记录 ID（从考场报考页独立投保时传入） */
    private Long examRegId;

    /** 防重复投保幂等键 */
    @Size(max = 64, message = "幂等键长度不能超过64个字符")
    private String idempotencyKey;

    /** 是否已阅读并确认保险条款（绝不默认勾选） */
    private Boolean agreedToTerms;

    /** 独立收银/沙箱支付确认标识 */
    private Boolean paymentConfirmed;
}
