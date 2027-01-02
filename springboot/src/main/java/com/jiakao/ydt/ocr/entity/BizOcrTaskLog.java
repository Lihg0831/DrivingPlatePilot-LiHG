package com.jiakao.ydt.ocr.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 证件 OCR 识别任务脱敏审计日志表（FEAT-02）。
 * 严禁存明文身份证号或完整 OCR 原始 JSON。
 */
@Data
@TableName("biz_ocr_task_log")
public class BizOcrTaskLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String sessionKey;
    private String docType;
    private Long mediaFileId;
    private String provider;
    private String status;
    private BigDecimal avgConfidence;
    private Integer extractedDiffFlag;
    private String extractedSummaryMasked;
    private Integer costCents;
    private LocalDateTime createdAt;
}
