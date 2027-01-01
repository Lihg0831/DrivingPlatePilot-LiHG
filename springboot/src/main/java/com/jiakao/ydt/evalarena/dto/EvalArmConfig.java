package com.jiakao.ydt.evalarena.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 评测臂配置（严格不包含任何 API Key 或网关地址字段，仅允许声明编排/模型/分级策略）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EvalArmConfig {

    @NotBlank(message = "评测组标签不能为空")
    @Size(max = 64, message = "评测组标签长度不能超过 64")
    private String label;

    /** 编排模式：l2 / supervisor */
    @NotBlank(message = "编排模式不能为空")
    private String orchestration = "l2";

    /** 可选目标模型名（例如 gemini-2.5-flash / gemini-2.5-pro / gemini-2.5-flash-lite） */
    @Size(max = 128, message = "模型名称长度不能超过 128")
    private String modelName;

    /** 是否启用智能分级模型路由 */
    private boolean tieringEnabled = false;
}
