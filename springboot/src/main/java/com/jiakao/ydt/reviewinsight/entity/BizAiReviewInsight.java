package com.jiakao.ydt.reviewinsight.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * AI 口碑多维语义标签与优缺点洞察缓存实体（V20261227）。
 */
@Data
@TableName("biz_ai_review_insight")
public class BizAiReviewInsight {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String targetType;
    private Long targetId;
    private Integer reviewCount;
    private Integer textReviewCount;
    private BigDecimal avgStars;
    private Long lastReviewId;
    private String sourceHash;
    private String summaryText;
    private String dimensionsJson;
    private String prosJson;
    private String consJson;
    private Integer aiGenerated;
    private String modelName;
    private LocalDateTime generatedAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
