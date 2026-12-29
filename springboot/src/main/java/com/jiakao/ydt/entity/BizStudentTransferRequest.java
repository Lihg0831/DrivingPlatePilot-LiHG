package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 学员换教练与退学流转申请（包 2 §2.1 / §6.1）。
 */
@Data
@TableName("biz_student_transfer_request")
public class BizStudentTransferRequest {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long schoolId;
    private Long studentId;
    private Long studentUserId;
    /** CHANGE_COACH / WITHDRAW */
    private String requestType;
    private Long fromCoachId;
    private Long toCoachId;
    private String reason;
    /** PENDING / APPROVED / REJECTED / CANCELLED */
    private String status;
    private Long handlerUserId;
    private String handleRemark;
    private LocalDateTime handledAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
