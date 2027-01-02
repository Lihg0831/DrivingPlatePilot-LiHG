package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.SysRefreshToken;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface SysRefreshTokenMapper extends BaseMapper<SysRefreshToken> {

    @Select("SELECT * FROM sys_refresh_token WHERE token_hash = #{tokenHash} FOR UPDATE")
    SysRefreshToken selectByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    @Update("UPDATE sys_refresh_token SET revoked = 1 WHERE family_id = #{familyId} AND revoked = 0")
    int revokeByFamilyId(@Param("familyId") String familyId);

    @Update("UPDATE sys_refresh_token SET revoked = 1 WHERE user_id = #{userId} AND revoked = 0")
    int revokeAllByUserId(@Param("userId") Long userId);

    @Select("""
            SELECT id
              FROM sys_refresh_token
             WHERE expires_at < #{cutoff}
             ORDER BY id ASC
             LIMIT #{limit}
            """)
    List<Long> selectExpiredIdsForCleanup(
            @Param("cutoff") LocalDateTime cutoff,
            @Param("limit") int limit);

    @Select("""
            SELECT id
              FROM sys_refresh_token
             WHERE revoked = 1
               AND create_time < #{cutoff}
             ORDER BY id ASC
             LIMIT #{limit}
            """)
    List<Long> selectRevokedIdsForCleanup(
            @Param("cutoff") LocalDateTime cutoff,
            @Param("limit") int limit);

    @Delete("""
            <script>
            DELETE FROM sys_refresh_token
             WHERE id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    int deleteBatchByIds(@Param("ids") List<Long> ids);
}
