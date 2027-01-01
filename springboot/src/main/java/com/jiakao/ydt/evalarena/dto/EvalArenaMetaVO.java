package com.jiakao.ydt.evalarena.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * 黄金评测竞技场元信息（黄金集规模、角色/场景分布、Gemini 可用性与预置方案）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalArenaMetaVO {

    private String datasetVersion;
    private int totalCases;
    private Map<String, Integer> roleCounts;
    private Map<String, Integer> categoryCounts;
    private boolean liveGeminiAvailable;
    private String activeGeminiModel;
    private String liveGeminiUnavailableReason;
    private List<EvalArenaPresetVO> presets;
}
