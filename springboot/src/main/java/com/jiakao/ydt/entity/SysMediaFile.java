package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 统一对象存储元数据与权限绑定表（包 2 §2.1 / §3）。
 */
@Data
@TableName("sys_media_file")
public class SysMediaFile {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String objectKey;
    /** LOCAL / S3 */
    private String storageProvider;
    private String bucket;
    /** AVATAR / QUALIFICATION_DOC / APPEAL_EVIDENCE / QUESTION_IMAGE / VENUE_MAP / CHAT_MEDIA */
    private String bizScope;
    /** PUBLIC / PRIVATE */
    private String visibility;
    private String originalFilename;
    private String mimeType;
    private Long sizeBytes;
    private String sha256;
    private Integer durationSec;
    private Integer width;
    private Integer height;
    private Long uploaderUserId;
    private Long uploaderGuestSessionId;
    private Long schoolId;
    private String ownerRefType;
    private Long ownerRefId;
    /** PENDING_BIND / BOUND / DELETED */
    private String bindStatus;
    private LocalDateTime expiresAt;
    /** 0正常 1已删除 */
    private Integer deleted;
    private LocalDateTime deletedAt;
    private Long deletedBy;
    private LocalDateTime createTime;
}
