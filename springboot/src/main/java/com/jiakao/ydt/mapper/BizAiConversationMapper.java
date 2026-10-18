package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.BizAiConversation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface BizAiConversationMapper extends BaseMapper<BizAiConversation> {

    @Select("""
            SELECT * FROM biz_ai_conversation
            WHERE id = #{id} AND user_id = #{userId} AND role_code = #{roleCode}
            FOR UPDATE
            """)
    BizAiConversation selectOwnedForUpdate(
            @Param("id") Long id,
            @Param("userId") Long userId,
            @Param("roleCode") String roleCode);

    @Update("""
            UPDATE biz_ai_conversation
            SET title = CASE WHEN message_count = 0 THEN #{title} ELSE title END,
                message_count = message_count + 2,
                last_message_at = #{completedAt},
                update_time = #{completedAt}
            WHERE id = #{id} AND user_id = #{userId} AND role_code = #{roleCode}
            """)
    int appendCompletedExchange(
            @Param("id") Long id,
            @Param("userId") Long userId,
            @Param("roleCode") String roleCode,
            @Param("title") String title,
            @Param("completedAt") LocalDateTime completedAt);
}
