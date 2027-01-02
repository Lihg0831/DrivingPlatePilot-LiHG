package com.jiakao.ydt.alert.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.alert.entity.BizAlertNotification;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface BizAlertNotificationMapper extends BaseMapper<BizAlertNotification> {

    @Select("""
            SELECT COUNT(*)
              FROM biz_alert_notification
             WHERE dedup_key = #{dedupKey}
               AND create_time >= #{since}
            """)
    long countRecentByDedupKey(@Param("dedupKey") String dedupKey, @Param("since") LocalDateTime since);

    @Select("""
            SELECT COUNT(*)
              FROM biz_alert_notification
             WHERE dedup_key = #{dedupKey}
               AND status = 'UNREAD'
            """)
    long countUnreadByDedupKey(@Param("dedupKey") String dedupKey);

    @Select("""
            SELECT COUNT(*)
              FROM biz_alert_notification
             WHERE sender_user_id = #{senderUserId}
               AND recipient_user_id = #{recipientUserId}
               AND alert_type = 'ACTION_REMINDER'
               AND create_time >= #{since}
            """)
    long countRecentManualReminders(
            @Param("senderUserId") Long senderUserId,
            @Param("recipientUserId") Long recipientUserId,
            @Param("since") LocalDateTime since);

    @Select("""
            SELECT id
              FROM biz_alert_notification
             WHERE status IN ('READ', 'HANDLED')
               AND create_time < #{cutoff}
             ORDER BY id ASC
             LIMIT #{limit}
            """)
    List<Long> selectLifecycleCleanableIds(
            @Param("cutoff") LocalDateTime cutoff,
            @Param("limit") int limit);

    @Delete("""
            <script>
            DELETE FROM biz_alert_notification
             WHERE id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    int deleteBatchByIds(@Param("ids") List<Long> ids);
}
