package com.jiakao.ydt.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

@Data
public class MockStartRequest {
    @NotNull(message = "科目不能为空")
    private Integer subject;

    /** RANDOM / SEQUENTIAL / SIMULATION / SMART_DRILL */
    private String mode = "RANDOM";

    /** 顺序做题起始题号（1-based） */
    @Min(1)
    private Integer startQuestionNo = 1;

    @Min(5)
    @Max(100)
    private Integer questionCount = 20;

    /** Whether to select from the authenticated user's wrong-book questions. */
    private boolean wrongBook = false;

    /** SMART_DRILL 可选聚焦章节（最多 64 码点） */
    private String chapter;

    /** SMART_DRILL 可选种子题 ID 列表（最多 20 题） */
    private List<Long> seedQuestionIds;

    /** 可选准驾车型过滤：C1/C2/A/B/D/E/F/ALL */
    private String licenseType;

    /** 可选地区编码过滤：HB/BJ/SH/GD/ALL */
    private String regionCode;

    /** 可选专项过滤：TRAFFIC_SIGN/POLICE_GESTURE/ALL */
    private String specialTopic;
}
