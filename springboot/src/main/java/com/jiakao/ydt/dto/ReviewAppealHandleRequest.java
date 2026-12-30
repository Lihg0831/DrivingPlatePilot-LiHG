package com.jiakao.ydt.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

/**
 * 管理员裁决评价申诉入参（包 2 §6.2）。
 */
@Data
public class ReviewAppealHandleRequest {

    /** UPHELD_HIDDEN / REJECTED */
    @JsonAlias({"status", "action"})
    private String decision;

    @JsonAlias({"remark"})
    private String handleRemark;
}
