package com.jiakao.ydt.reviewinsight.dto;

/**
 * 统一口碑标签模型（确定性词典带真实出现次数；LLM 新增语义标签 {@code count = null}）。
 */
public record InsightTagVO(String label, Integer count) {
}
