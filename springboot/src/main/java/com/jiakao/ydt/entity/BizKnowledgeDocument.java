package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_knowledge_document")
public class BizKnowledgeDocument {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String title;
    private String fileName;
    private String fileType;
    private Long fileSize;
    private String fileSha256;
    private String category;
    private Integer subject;
    private Integer chunkSize;
    private Integer chunkOverlap;
    private Integer chunkCount;
    private Integer indexedChunkCount;
    private String status;
    private Boolean enabled;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String lastError;
    private Long uploadedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
