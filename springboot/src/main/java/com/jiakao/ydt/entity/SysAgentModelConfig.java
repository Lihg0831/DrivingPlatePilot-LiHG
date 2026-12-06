package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * Immutable revision row of {@code sys_agent_model_config} (SPEC-01 §9.1).
 *
 * <p>Sensitive cryptographic fields are excluded from {@link #toString()} so they never leak into logs.</p>
 */
@Data
@ToString(exclude = {"apiKeyCiphertext", "apiKeyNonce", "apiKeyFingerprint"})
@TableName("sys_agent_model_config")
public class SysAgentModelConfig {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String scopeCode;
    private Integer revision;
    private String providerType;
    private String baseUrl;
    private String modelName;
    private String apiKeyCiphertext;
    private String apiKeyNonce;
    private String apiKeyFingerprint;
    private String apiKeyBoundOrigin;
    private Integer keyVersion;
    private Boolean useConfig;
    private String changeNote;
    private Long createdBy;
    private LocalDateTime createTime;
}
