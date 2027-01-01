package com.jiakao.ydt.billing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_training_agreement")
public class BizTrainingAgreement {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String agreementNo;
    private Long orderId;
    private Long templateId;
    private String templateVersion;
    private Long schoolId;
    private Long studentUserId;
    private Long enrollmentId;
    private String title;
    @TableField("party_a_snapshot_json")
    private String partyASnapshotJson;
    @TableField("party_b_snapshot_json")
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
