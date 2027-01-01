package com.jiakao.ydt.studyplus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.studyplus.entity.BizStudyCheckin;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Mapper
public interface BizStudyCheckinMapper extends BaseMapper<BizStudyCheckin> {

    @Insert("""
            INSERT INTO biz_study_checkin
                (user_id, checkin_date, questions_count, correct_count, study_minutes, audio_minutes, sim_count,
                 create_time, update_time)
            VALUES
                (#{userId}, #{checkinDate}, #{questionsCount}, #{correctCount}, #{studyMinutes}, #{audioMinutes}, #{simCount},
                 #{now}, #{now})
            ON DUPLICATE KEY UPDATE
                questions_count = questions_count + VALUES(questions_count),
                correct_count = correct_count + VALUES(correct_count),
                study_minutes = study_minutes + VALUES(study_minutes),
                audio_minutes = audio_minutes + VALUES(audio_minutes),
                sim_count = sim_count + VALUES(sim_count),
                update_time = VALUES(update_time)
            """)
    int upsertIncrement(
            @Param("userId") Long userId,
            @Param("checkinDate") LocalDate checkinDate,
            @Param("questionsCount") int questionsCount,
            @Param("correctCount") int correctCount,
            @Param("studyMinutes") int studyMinutes,
            @Param("audioMinutes") int audioMinutes,
            @Param("simCount") int simCount,
            @Param("now") LocalDateTime now);
}
