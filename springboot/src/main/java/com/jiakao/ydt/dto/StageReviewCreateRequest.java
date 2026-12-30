package com.jiakao.ydt.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 学员分阶段评价入参（包 2 §6.2，独立落库 biz_stage_review）。
 */
@Data
public class StageReviewCreateRequest {

    /** SUBJECT2 / SUBJECT3 / GRADUATION */
    @NotBlank(message = "请选择评价阶段")
    private String stageCode;

    @NotNull(message = "请对驾校打分")
    @Min(value = 1, message = "评分须在 1 到 5 星之间")
    @Max(value = 5, message = "评分须在 1 到 5 星之间")
    private Integer schoolStars;

    @NotNull(message = "请对教练打分")
    @Min(value = 1, message = "评分须在 1 到 5 星之间")
    @Max(value = 5, message = "评分须在 1 到 5 星之间")
    private Integer coachStars;

    @Size(max = 500, message = "评价正文不能超过 500 字")
    private String content;
}
