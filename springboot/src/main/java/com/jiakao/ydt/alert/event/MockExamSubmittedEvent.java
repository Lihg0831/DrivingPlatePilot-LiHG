package com.jiakao.ydt.alert.event;

import java.time.LocalDateTime;

/** 学员提交模拟考试后发布的领域事件（供教练实时监测引擎异步消费）。 */
public record MockExamSubmittedEvent(
        Long userId,
        Integer subject,
        Integer score,
        LocalDateTime submittedAt) {
}
