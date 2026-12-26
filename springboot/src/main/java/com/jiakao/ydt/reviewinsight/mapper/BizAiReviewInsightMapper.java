package com.jiakao.ydt.reviewinsight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.reviewinsight.entity.BizAiReviewInsight;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

/**
 * AI 口碑洞察缓存 Mapper，提供原子 Upsert 避免并发唯一键冲突与降级覆盖。
 */
@Mapper
public interface BizAiReviewInsightMapper extends BaseMapper<BizAiReviewInsight> {

    /**
     * 原子写入或更新单目标口碑洞察缓存。
     *
     * <p>注意 MySQL {@code ON DUPLICATE KEY UPDATE} 按从左到右顺序求值：
     * 所有受保护内容列均排在 {@code ai_generated} 与 {@code source_hash} 赋值之前，
     * 从而确保同 {@code source_hash} 下 {@code ai_generated=0} 的确定性底座写入绝不会覆盖已完成的
     * {@code ai_generated=1} LLM 精炼结果。</p>
     */
    @Insert("""
            INSERT INTO biz_ai_review_insight (
                target_type, target_id, review_count, text_review_count, avg_stars,
                last_review_id, source_hash, summary_text, dimensions_json,
                pros_json, cons_json, ai_generated, model_name, generated_at
            ) VALUES (
                #{targetType}, #{targetId}, #{reviewCount}, #{textReviewCount}, #{avgStars},
                #{lastReviewId}, #{sourceHash}, #{summaryText}, #{dimensionsJson},
                #{prosJson}, #{consJson}, #{aiGenerated}, #{modelName}, #{generatedAt}
            )
            ON DUPLICATE KEY UPDATE
                review_count = VALUES(review_count),
                text_review_count = VALUES(text_review_count),
                avg_stars = VALUES(avg_stars),
                last_review_id = VALUES(last_review_id),
                summary_text = IF(VALUES(source_hash) = source_hash AND ai_generated = 1 AND VALUES(ai_generated) = 0, summary_text, VALUES(summary_text)),
                dimensions_json = IF(VALUES(source_hash) = source_hash AND ai_generated = 1 AND VALUES(ai_generated) = 0, dimensions_json, VALUES(dimensions_json)),
                pros_json = IF(VALUES(source_hash) = source_hash AND ai_generated = 1 AND VALUES(ai_generated) = 0, pros_json, VALUES(pros_json)),
                cons_json = IF(VALUES(source_hash) = source_hash AND ai_generated = 1 AND VALUES(ai_generated) = 0, cons_json, VALUES(cons_json)),
                model_name = IF(VALUES(source_hash) = source_hash AND ai_generated = 1 AND VALUES(ai_generated) = 0, model_name, VALUES(model_name)),
                generated_at = IF(VALUES(source_hash) = source_hash AND ai_generated = 1 AND VALUES(ai_generated) = 0, generated_at, VALUES(generated_at)),
                ai_generated = IF(VALUES(source_hash) = source_hash AND ai_generated = 1 AND VALUES(ai_generated) = 0, ai_generated, VALUES(ai_generated)),
                source_hash = VALUES(source_hash),
                update_time = CURRENT_TIMESTAMP
            """)
    int upsertInsight(BizAiReviewInsight row);
}
