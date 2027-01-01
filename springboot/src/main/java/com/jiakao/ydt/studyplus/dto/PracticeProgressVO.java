package com.jiakao.ydt.studyplus.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class PracticeProgressVO {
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
    private LocalDateTime updateTime;
}
