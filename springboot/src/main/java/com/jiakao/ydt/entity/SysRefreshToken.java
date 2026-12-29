package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Refresh Token 轮换与重放检测记录（§4.1）。
 */
@Data
@TableName("sys_refresh_token")
public class SysRefreshToken {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String familyId;
    @JsonIgnore
    private String tokenHash;
    private LocalDateTime expiresAt;
    /** 0有效 1已吊销或已轮换 */
    private Integer revoked;
    @JsonIgnore
    private String replacedByHash;
    private String clientIp;
    private LocalDateTime createTime;
}
