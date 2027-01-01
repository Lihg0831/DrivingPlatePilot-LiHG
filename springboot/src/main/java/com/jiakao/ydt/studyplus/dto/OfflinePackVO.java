package com.jiakao.ydt.studyplus.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class OfflinePackVO {
    private String packKey;
    private String version;
    private LocalDateTime generatedAt;
    private Integer subject;
    private String licenseType;
    private String regionCode;
    private int total;
    private List<StudyQuestionItemVO> questions;
}
