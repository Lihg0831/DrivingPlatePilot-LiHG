package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.SysRefreshToken;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface SysRefreshTokenMapper extends BaseMapper<SysRefreshToken> {

    @Select("SELECT * FROM sys_refresh_token WHERE token_hash = #{tokenHash} FOR UPDATE")
    SysRefreshToken selectByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    @Update("UPDATE sys_refresh_token SET revoked = 1 WHERE family_id = #{familyId} AND revoked = 0")
    int revokeByFamilyId(@Param("familyId") String familyId);

    @Update("UPDATE sys_refresh_token SET revoked = 1 WHERE user_id = #{userId} AND revoked = 0")
    int revokeAllByUserId(@Param("userId") Long userId);
}
