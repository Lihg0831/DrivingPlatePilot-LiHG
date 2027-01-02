package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.BizMockExamSession;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface BizMockExamSessionMapper extends BaseMapper<BizMockExamSession> {

    /**
     * Compare-and-set transition prevents two concurrent submit requests from
     * both producing an exam record.
     */
    @Update("""
            UPDATE biz_mock_exam_session
            SET status = 'SUBMITTED', submitted_at = #{submittedAt}
            WHERE id = #{id}
              AND status = 'ACTIVE'
              AND expires_at > #{now}
            """)
    int markSubmittedIfActive(
            @Param("id") Long id,
            @Param("submittedAt") LocalDateTime submittedAt,
            @Param("now") LocalDateTime now);

    @Update("""
            UPDATE biz_mock_exam_session
            SET status = 'EXPIRED'
            WHERE id = #{id}
              AND status = 'ACTIVE'
              AND expires_at <= #{now}
            """)
    int markExpiredIfActive(@Param("id") Long id, @Param("now") LocalDateTime now);

    @Select("""
            SELECT id
              FROM biz_mock_exam_session
             WHERE expires_at < #{cutoff}
             ORDER BY id ASC
             LIMIT #{limit}
            """)
    List<Long> selectLifecycleCleanableIds(
            @Param("cutoff") LocalDateTime cutoff,
            @Param("limit") int limit);

    @Delete("""
            <script>
            DELETE FROM biz_mock_exam_session
             WHERE id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    int deleteBatchByIds(@Param("ids") List<Long> ids);
}
