package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * Append-only revision mapper for {@code sys_agent_model_config} (SPEC-01 FR-01-04 / §9.1).
 */
@Mapper
public interface SysAgentModelConfigMapper extends BaseMapper<SysAgentModelConfig> {

    @Select("SELECT id, scope_code, revision, provider_type, base_url, model_name, " +
            "api_key_ciphertext, api_key_nonce, api_key_fingerprint, api_key_bound_origin, " +
            "key_version, use_config, change_note, created_by, create_time " +
            "FROM sys_agent_model_config " +
            "WHERE scope_code = #{scopeCode} " +
            "ORDER BY revision DESC LIMIT 1")
    SysAgentModelConfig selectLatestByScope(@Param("scopeCode") String scopeCode);

    @Select("SELECT id, scope_code, revision, provider_type, base_url, model_name, " +
            "api_key_ciphertext, api_key_nonce, api_key_fingerprint, api_key_bound_origin, " +
            "key_version, use_config, change_note, created_by, create_time " +
            "FROM sys_agent_model_config " +
            "WHERE scope_code = #{scopeCode} AND revision = #{revision} LIMIT 1")
    SysAgentModelConfig selectByScopeAndRevision(
            @Param("scopeCode") String scopeCode,
            @Param("revision") int revision);

    @Select("SELECT id, scope_code, revision, provider_type, base_url, model_name, " +
            "api_key_ciphertext, api_key_nonce, api_key_fingerprint, api_key_bound_origin, " +
            "key_version, use_config, change_note, created_by, create_time " +
            "FROM sys_agent_model_config " +
            "WHERE scope_code = #{scopeCode} " +
            "ORDER BY revision DESC LIMIT #{limit} OFFSET #{offset}")
    List<SysAgentModelConfig> selectRevisionsByScope(
            @Param("scopeCode") String scopeCode,
            @Param("offset") int offset,
            @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM sys_agent_model_config WHERE scope_code = #{scopeCode}")
    long countByScope(@Param("scopeCode") String scopeCode);
}
