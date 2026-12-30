package com.jiakao.ydt.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

/**
 * 驾校或管理员审批换教练/退学申请入参（包 2 §6.1）。
 */
@Data
public class StudentTransferHandleRequest {

    /** APPROVE / REJECT（兼容 APPROVED / REJECTED） */
    @JsonAlias({"status", "action"})
    private String decision;

    @JsonAlias({"remark"})
    private String handleRemark;
}
