package com.jiakao.ydt.billing.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 电子培训协议签署快照视图对象。
 */
@Data
public class TrainingAgreementVO {
    private Long id;
    private String agreementNo;
    private Long orderId;
    private Long templateId;
    private String templateVersion;
    private Long schoolId;
    private String schoolName;
    private Long studentUserId;
    private Long enrollmentId;
    private String title;
    private String partyASnapshotJson;
    private String partyBSnapshotJson;
    private String packageSnapshotJson;
    private String contentHtml;
    private String contentSha256;
    private Long archiveFileId;
    private String status;
    private String signedIp;
    private LocalDateTime signedAt;
    private LocalDateTime createTime;
}
