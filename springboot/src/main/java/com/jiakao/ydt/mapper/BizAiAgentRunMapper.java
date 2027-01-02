package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.BizAiAgentRun;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface BizAiAgentRunMapper extends BaseMapper<BizAiAgentRun> {

    @Update("""
            UPDATE biz_ai_agent_run
               SET lease_owner = #{leaseOwner},
                   lease_heartbeat_at = #{now},
                   lease_expires_at = #{leaseExpiresAt}
             WHERE id = #{runId}
               AND status = 'RUNNING'
            """)
    int claimLease(
            @Param("runId") long runId,
            @Param("leaseOwner") String leaseOwner,
            @Param("now") LocalDateTime now,
            @Param("leaseExpiresAt") LocalDateTime leaseExpiresAt);

    @Update("""
            UPDATE biz_ai_agent_run
               SET lease_heartbeat_at = #{now},
                   lease_expires_at = #{leaseExpiresAt}
             WHERE id = #{runId}
               AND lease_owner = #{leaseOwner}
               AND status = 'RUNNING'
            """)
    int renewLease(
            @Param("runId") long runId,
            @Param("leaseOwner") String leaseOwner,
            @Param("now") LocalDateTime now,
            @Param("leaseExpiresAt") LocalDateTime leaseExpiresAt);

    @Update("""
            UPDATE biz_ai_agent_run
               SET status = 'FAILED',
                   degraded = 0,
                   error_type = 'Interrupted',
                   error_message = 'Agent 运行超时或服务中断',
                   completed_at = #{now},
                   update_time = #{now},
                   duration_ms = GREATEST(0, COALESCE(TIMESTAMPDIFF(MICROSECOND, started_at, #{now}) / 1000, 0))
             WHERE status = 'RUNNING'
               AND (
                     (lease_expires_at IS NOT NULL AND lease_expires_at < #{now})
                  OR (lease_expires_at IS NULL AND expires_at < #{now})
                   )
            """)
    int recoverExpiredLeases(@Param("now") LocalDateTime now);

    @Update("""
            UPDATE biz_ai_agent_run
               SET status = 'FAILED',
                   degraded = 0,
                   error_type = 'Interrupted',
                   error_message = 'Agent 运行超时或服务中断',
                   completed_at = #{now},
                   update_time = #{now},
                   duration_ms = GREATEST(0, COALESCE(TIMESTAMPDIFF(MICROSECOND, started_at, #{now}) / 1000, 0))
             WHERE status = 'RUNNING'
               AND expires_at < #{now}
            """)
    int recoverExpiredWithoutLeaseColumns(@Param("now") LocalDateTime now);

    @Select("""
            SELECT id
              FROM biz_ai_agent_run
             WHERE status IN ('SUCCEEDED', 'DEGRADED', 'FAILED')
               AND create_time < #{cutoff}
             ORDER BY id ASC
             LIMIT #{limit}
            """)
    List<Long> selectLifecycleArchivableIds(
            @Param("cutoff") LocalDateTime cutoff,
            @Param("limit") int limit);

    @Insert("""
            <script>
            INSERT IGNORE INTO biz_ai_agent_run_archive (
                source_id, user_id, role_code, agent_type, graph_id,
                model_scope_code, model_global_revision, model_role_revision,
                model_name, model_base_url, model_config_source,
                title, request_json, result_json, tool_trace_json, trajectory_json,
                status, degraded, summary, error_type, error_message,
                started_at, queued_at, queue_wait_ms, first_feedback_ms,
                llm_calls, tool_calls, input_tokens, output_tokens, cached_tokens,
                usage_source, degraded_reason_code,
                expires_at, lease_owner, lease_heartbeat_at, lease_expires_at,
                completed_at, duration_ms, create_time, update_time, archived_at
            )
            SELECT
                id, user_id, role_code, agent_type, graph_id,
                model_scope_code, model_global_revision, model_role_revision,
                model_name, model_base_url, model_config_source,
                title, request_json, result_json, tool_trace_json, trajectory_json,
                status, degraded, summary, error_type, error_message,
                started_at, queued_at, queue_wait_ms, first_feedback_ms,
                llm_calls, tool_calls, input_tokens, output_tokens, cached_tokens,
                usage_source, degraded_reason_code,
                expires_at, lease_owner, lease_heartbeat_at, lease_expires_at,
                completed_at, duration_ms, create_time, update_time, #{archivedAt}
              FROM biz_ai_agent_run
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
            DELETE FROM biz_ai_agent_run
             WHERE id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    int deleteBatchByIds(@Param("ids") List<Long> ids);
}
