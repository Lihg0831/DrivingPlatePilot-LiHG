package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.Instant;

@Data
@TableName("biz_rag_question_index_map")
public class BizRagQuestionIndexMap {

    @TableId(type = IdType.INPUT)
    private Long questionId;
    private Integer subject;
    private String vectorId;
    private String contentHash;
    private Boolean dirty;
    private Instant indexedAt;
}
