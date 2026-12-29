package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.SysSchoolInviteCode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface SysSchoolInviteCodeMapper extends BaseMapper<SysSchoolInviteCode> {

    @Select("SELECT * FROM sys_school_invite_code WHERE code = #{code} FOR UPDATE")
    SysSchoolInviteCode selectByCodeForUpdate(@Param("code") String code);

    @Update("UPDATE sys_school_invite_code SET used_count = used_count + 1 "
            + "WHERE id = #{id} AND status = 1 AND used_count < max_uses "
            + "AND (expires_at IS NULL OR expires_at > #{now})")
    int incrementUsedCountIfAvailable(@Param("id") Long id, @Param("now") LocalDateTime now);
}
