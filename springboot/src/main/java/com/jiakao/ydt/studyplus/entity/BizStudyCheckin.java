package com.jiakao.ydt.studyplus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("biz_study_checkin")
public class BizStudyCheckin {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private LocalDate checkinDate;
    private Integer questionsCount;
    private Integer correctCount;
    private Integer studyMinutes;
    private Integer audioMinutes;
    private Integer simCount;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
