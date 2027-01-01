package com.jiakao.ydt.evalarena.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 触发黄金评测竞技场回放请求体。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class StartEvalArenaRunRequest {

    @Size(max = 128, message = "评测标题长度不能超过 128")
    private String title;

    private String datasetVersion = "v1";

    /** ALL / STUDENT / COACH / SCHOOL / ADMIN */
    private String filterRole = "ALL";

    @Min(value = 1, message = "抽样数量不能小于 1")
    @Max(value = 104, message = "抽样数量不能超过 104")
    private Integer sampleSize = 104;

    /** DETERMINISTIC_SIM / LIVE_GEMINI */
    private String executionMode = "DETERMINISTIC_SIM";

    @NotNull(message = "基准组配置不能为空")
    @Valid
    private EvalArmConfig baseline;

    @Valid
    private EvalArmConfig candidate;
}
