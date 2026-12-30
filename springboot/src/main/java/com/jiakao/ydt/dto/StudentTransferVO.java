package com.jiakao.ydt.dto;

import com.jiakao.ydt.entity.BizStudentTransferRequest;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 学员换教练/退学申请视图对象（包 2 §6.1）。
 */
@Data
public class StudentTransferVO {

    private Long id;
    private Long schoolId;
    private String schoolName;
    private Long studentId;
    private Long studentUserId;
    private String studentName;
    private Integer learningStage;
    private String requestType;
    private Long fromCoachId;
    private String fromCoachName;
    private Long toCoachId;
    private String toCoachName;
    private String reason;
    private String status;
    private Long handlerUserId;
    private String handlerName;
    private String handleRemark;
    private LocalDateTime handledAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private Integer cancelledAppointmentCount;
    private Integer closedExamRegistrationCount;

    public static StudentTransferVO from(
            BizStudentTransferRequest r,
            String schoolName,
            String studentName,
            Integer learningStage,
            String fromCoachName,
            String toCoachName,
            String handlerName) {
        StudentTransferVO vo = new StudentTransferVO();
        vo.setId(r.getId());
        vo.setSchoolId(r.getSchoolId());
        vo.setSchoolName(schoolName);
        vo.setStudentId(r.getStudentId());
        vo.setStudentUserId(r.getStudentUserId());
        vo.setStudentName(studentName);
        vo.setLearningStage(learningStage);
        vo.setRequestType(r.getRequestType());
        vo.setFromCoachId(r.getFromCoachId());
        vo.setFromCoachName(fromCoachName);
        vo.setToCoachId(r.getToCoachId());
        vo.setToCoachName(toCoachName);
        vo.setReason(r.getReason());
        vo.setStatus(r.getStatus());
        vo.setHandlerUserId(r.getHandlerUserId());
        vo.setHandlerName(handlerName);
        vo.setHandleRemark(r.getHandleRemark());
        vo.setHandledAt(r.getHandledAt());
        vo.setCreateTime(r.getCreateTime());
        vo.setUpdateTime(r.getUpdateTime());
        return vo;
    }
}
