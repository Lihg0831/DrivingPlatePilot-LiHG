package com.jiakao.ydt.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 自助注册返回结果：明确标识账号是否进入待审核状态。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RegisterResultVO {
    private boolean pendingReview;
    private String message;
}
