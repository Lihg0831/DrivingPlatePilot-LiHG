package com.jiakao.ydt.alert.event;

import java.time.LocalDate;

/** 考场真实考试结果录入（PASSED / FAILED）后发布的领域事件。 */
public record ExamResultRecordedEvent(
        Long registrationId,
        Long schoolId,
        Long studentId,
        String examSubject,
        String status,
        Integer examScore,
        LocalDate examDate) {
}
