package com.jiakao.ydt.compliance.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * PIPL 合规中心配置属性（FEAT-04）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.compliance")
public class ComplianceProperties {

    /** 是否启用写接口协议同意门禁（未同意最新重大版本返回 40301） */
    private boolean enforceConsentGate = true;

    /** 为 true 时仅当数据库已发布重大协议版本后才启用门禁，保护未播种数据的测试环境 */
    private boolean requireWhenSeededOnly = true;

    /** 账号注销冷静期天数（默认 7 天） */
    private int deletionCooldownDays = 7;

    /** 个人数据导出签名链接有效期秒数（默认 24 小时 = 86400s） */
    private long exportTtlSeconds = 86400L;

    /** 注销验证码有效期秒数（默认 5 分钟 = 300s） */
    private int deletionCodeTtlSeconds = 300;

    /** 注销验证码最大错误次数（默认 5 次） */
    private int deletionCodeMaxAttempts = 5;

    /** ICP 备案号（环境变量 ICP_BEIAN_NO） */
    private String icpBeianNo = "";

    /** 公安备案号（环境变量 PUBLIC_SECURITY_BEIAN_NO） */
    private String publicSecurityBeianNo = "";
}
