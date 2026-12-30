package com.jiakao.ydt.dto;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class ReviewPublicVO {
    private Long id;
    private String schoolName;
    private String coachName;
    private Integer schoolStars;
    private Integer coachStars;
    private String content;
    private String reviewerLabel;
    private String schoolReply;
    private LocalDateTime schoolReplyAt;
    private LocalDateTime createTime;
}

