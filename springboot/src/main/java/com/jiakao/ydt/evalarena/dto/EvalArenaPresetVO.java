package com.jiakao.ydt.evalarena.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 预置对比方案模板。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EvalArenaPresetVO {

    private String key;
    private String name;
    private String description;
    private EvalArmConfig baseline;
    private EvalArmConfig candidate;
    private String recommendedMode;
}
