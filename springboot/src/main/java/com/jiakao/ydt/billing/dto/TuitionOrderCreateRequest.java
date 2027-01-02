package com.jiakao.ydt.billing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 学员选班下单请求。
 */
@Data
public class TuitionOrderCreateRequest {
    @NotNull(message = "请选择班型套餐")
    private Long packageId;

    /** 可选意向教练ID */
    private Long coachId;

    @NotBlank(message = "请填写报名人姓名")
    @Size(max = 64, message = "姓名长度不能超过64个字符")
    private String applicantName;

    @NotBlank(message = "请填写联系电话")
    @Size(max = 32, message = "联系电话长度不能超过32个字符")
    private String phone;

    @Size(max = 128, message = "邮箱长度不能超过128个字符")
    private String email;

    /** 可选身份证号（仅用于脱敏生成协议乙方快照，不直接明文落协议） */
    @Size(max = 32, message = "身份证号长度不能超过32个字符")
    private String idCardNo;

    /** FULL / INSTALLMENT */
    @NotBlank(message = "请选择支付方式")
    private String paymentMode;

    @NotNull(message = "请先阅读并同意电子培训协议")
    private Boolean agreedToTerms;

    /** 是否加购「不过包赔」考试险（必须由用户显式勾选，严禁默认勾选） */
    private Boolean insuranceSelected;

    @Size(max = 255, message = "订单备注长度不能超过255个字符")
    private String remark;
}
