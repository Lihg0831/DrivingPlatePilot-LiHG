package com.jiakao.ydt.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 驾校提起评价申诉入参（包 2 §6.2，可附 APPEAL_EVIDENCE 佐证图）。
 */
@Data
public class ReviewAppealCreateRequest {

    /** FINAL_REVIEW / STAGE_REVIEW */
    @NotBlank(message = "请指定评价类型")
    private String reviewType;

    @NotNull(message = "请指定目标评价 ID")
    private Long reviewId;

    @NotBlank(message = "请填写申诉理由")
    @Size(min = 10, max = 512, message = "申诉理由长度须在 10 到 512 字之间")
    private String reason;

    /** 可选佐证图 sys_media_file.id（scope 须为 APPEAL_EVIDENCE 且归属本校） */
    private Long evidenceFileId;
}
