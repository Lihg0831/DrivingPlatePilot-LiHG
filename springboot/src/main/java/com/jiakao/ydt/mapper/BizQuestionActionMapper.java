package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.BizQuestionAction;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Mapper
public interface BizQuestionActionMapper extends BaseMapper<BizQuestionAction> {
    default List<BizQuestionAction> selectByUserAndQuestionIds(Long userId, Collection<Long> questionIds) {
        if (userId == null || questionIds == null || questionIds.isEmpty()) return List.of();
        return selectList(new LambdaQueryWrapper<BizQuestionAction>()
                .eq(BizQuestionAction::getUserId, userId)
                .in(BizQuestionAction::getQuestionId, questionIds));
    }

    @Insert("""
            INSERT INTO biz_question_action
                (user_id, question_id, favorite, marked, create_time, update_time)
            VALUES
                (#{userId}, #{questionId}, #{favorite}, #{marked}, #{now}, #{now})
            ON DUPLICATE KEY UPDATE
                favorite = #{favorite}, marked = #{marked}, update_time = #{now}
            """)
    int upsertState(@Param("userId") Long userId, @Param("questionId") Long questionId,
                    @Param("favorite") boolean favorite, @Param("marked") boolean marked,
                    @Param("now") LocalDateTime now);
}
