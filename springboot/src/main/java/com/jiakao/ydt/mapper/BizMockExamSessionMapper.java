package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.BizMockExamSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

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
}
