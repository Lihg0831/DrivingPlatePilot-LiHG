package com.jiakao.ydt.chat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface BizChatMessageMapper extends BaseMapper<BizChatMessage> {

    @Select("""
            SELECT id
              FROM biz_chat_message
             WHERE create_time < #{cutoff}
               AND is_pinned_essence = 0
             ORDER BY id ASC
             LIMIT #{limit}
            """)
    List<Long> selectLifecycleArchivableIds(
            @Param("cutoff") LocalDateTime cutoff,
            @Param("limit") int limit);

    @Insert("""
            <script>
            INSERT IGNORE INTO biz_chat_message_archive (
                source_id, conversation_id, client_msg_id, sender_identity_type,
                sender_user_id, sender_guest_session_id, sender_role, sender_name_snapshot,
                msg_type, content, payload_json, reply_to_msg_id, reply_snapshot_json,
                mention_user_ids_json, mention_all, is_pinned_essence,
                pinned_essence_by, pinned_essence_at, recalled, recalled_at,
                create_time, archived_at
            )
            SELECT
                id, conversation_id, client_msg_id, sender_identity_type,
                sender_user_id, sender_guest_session_id, sender_role, sender_name_snapshot,
                msg_type, content, payload_json, reply_to_msg_id, reply_snapshot_json,
                mention_user_ids_json, mention_all, is_pinned_essence,
                pinned_essence_by, pinned_essence_at, recalled, recalled_at,
                create_time, #{archivedAt}
              FROM biz_chat_message
             WHERE id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    int archiveBatchByIds(
            @Param("ids") List<Long> ids,
            @Param("archivedAt") LocalDateTime archivedAt);

    @Delete("""
            <script>
            DELETE FROM biz_chat_message
             WHERE id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    int deleteBatchByIds(@Param("ids") List<Long> ids);
}
