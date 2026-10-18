package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_wrong_book")
public class BizWrongBook {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long questionId;
    @TableField("wrong_count")
    private Integer wrongTimes;
    @TableField("last_wrong_answer")
    private String lastWrongAnswer;
    @TableField("correct_answer")
    private String correctAnswer;
    @TableField("update_time")
    private LocalDateTime lastWrongAt;
    private LocalDateTime createTime;
}
