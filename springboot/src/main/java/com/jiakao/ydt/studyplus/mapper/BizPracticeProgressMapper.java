package com.jiakao.ydt.studyplus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.studyplus.entity.BizPracticeProgress;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

@Mapper
public interface BizPracticeProgressMapper extends BaseMapper<BizPracticeProgress> {

    @Insert("""
            INSERT INTO biz_practice_progress
                (user_id, subject, license_type, region_code, special_topic, practice_mode,
                 last_question_id, last_index, total_count, answered_count, correct_count,
                 create_time, update_time)
            VALUES
                (#{userId}, #{subject}, #{licenseType}, #{regionCode}, #{specialTopic}, #{practiceMode},
                 #{lastQuestionId}, #{lastIndex}, #{totalCount}, #{answeredCount}, #{correctCount},
                 #{now}, #{now})
            ON DUPLICATE KEY UPDATE
                last_question_id = VALUES(last_question_id),
                last_index = VALUES(last_index),
                total_count = VALUES(total_count),
                answered_count = VALUES(answered_count),
                correct_count = VALUES(correct_count),
                update_time = VALUES(update_time)
            """)
    int upsertProgress(
            @Param("userId") Long userId,
            @Param("subject") Integer subject,
            @Param("licenseType") String licenseType,
            @Param("regionCode") String regionCode,
            @Param("specialTopic") String specialTopic,
            @Param("practiceMode") String practiceMode,
            @Param("lastQuestionId") Long lastQuestionId,
            @Param("lastIndex") Integer lastIndex,
            @Param("totalCount") Integer totalCount,
            @Param("answeredCount") Integer answeredCount,
            @Param("correctCount") Integer correctCount,
            @Param("now") LocalDateTime now);
}
