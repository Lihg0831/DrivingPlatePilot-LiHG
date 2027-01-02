package com.jiakao.ydt.compliance.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_legal_document")
public class SysLegalDocument {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** PRIVACY_POLICY / TERMS_OF_SERVICE / THIRD_PARTY_SHARING */
    private String docType;
    private String version;
    private String title;
    private String contentMd;
    /** 1 重大变更需重新同意 / 0 一般修订 */
    private Integer isMajor;
    /** 1 当前生效 / 0 历史归档 */
    private Integer isCurrent;
    private LocalDateTime effectiveAt;
    private Long createdBy;
    private LocalDateTime createdAt;
}
