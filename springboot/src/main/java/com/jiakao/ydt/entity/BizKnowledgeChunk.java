package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_knowledge_chunk")
public class BizKnowledgeChunk {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long docId;
    private Integer chunkIndex;
    private String vectorId;
    private String heading;
    private String content;
    private Integer charCount;
    private String contentHash;
    private Boolean indexed;
    private LocalDateTime createTime;
}
