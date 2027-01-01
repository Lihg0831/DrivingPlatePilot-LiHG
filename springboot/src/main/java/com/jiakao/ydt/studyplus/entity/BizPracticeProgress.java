package com.jiakao.ydt.studyplus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_practice_progress")
public class BizPracticeProgress {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Integer subject;
    private String licenseType;
    private String regionCode;
    private String specialTopic;
    private String practiceMode;
    private Long lastQuestionId;
    private Integer lastIndex;
    private Integer totalCount;
    private Integer answeredCount;
    private Integer correctCount;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
