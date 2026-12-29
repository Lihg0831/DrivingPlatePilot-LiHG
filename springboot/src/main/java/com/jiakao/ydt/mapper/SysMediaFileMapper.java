package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.SysMediaFile;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface SysMediaFileMapper extends BaseMapper<SysMediaFile> {

    @Update("UPDATE sys_media_file "
            + "SET bind_status = 'BOUND', owner_ref_type = #{ownerRefType}, owner_ref_id = #{ownerRefId}, expires_at = NULL "
            + "WHERE id = #{id} AND biz_scope = #{expectedScope} AND bind_status = 'PENDING_BIND' "
            + "AND deleted = 0 AND (expires_at IS NULL OR expires_at > #{now})")
    int bindPendingFile(
            @Param("id") Long id,
            @Param("expectedScope") String expectedScope,
            @Param("ownerRefType") String ownerRefType,
            @Param("ownerRefId") Long ownerRefId,
            @Param("now") LocalDateTime now);
}
