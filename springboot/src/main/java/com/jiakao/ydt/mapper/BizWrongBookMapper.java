package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.BizWrongBook;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

@Mapper
public interface BizWrongBookMapper extends BaseMapper<BizWrongBook> {

    /**
     * Requires uk_user_question. The database performs the increment atomically
     * so concurrent exam submissions cannot create duplicate wrong-book rows.
     */
    @Insert("""
            INSERT INTO biz_wrong_book
                (user_id, question_id, wrong_count, last_wrong_answer, correct_answer, create_time, update_time)
            VALUES
                (#{userId}, #{questionId}, 1, #{lastWrongAnswer}, #{correctAnswer}, #{now}, #{now})
            ON DUPLICATE KEY UPDATE
                wrong_count = wrong_count + 1,
                last_wrong_answer = VALUES(last_wrong_answer),
                correct_answer = VALUES(correct_answer),
                update_time = VALUES(update_time)
            """)
    int upsertWrongBook(
            @Param("userId") Long userId,
            @Param("questionId") Long questionId,
            @Param("lastWrongAnswer") String lastWrongAnswer,
            @Param("correctAnswer") String correctAnswer,
            @Param("now") LocalDateTime now);
}
