package com.jiakao.ydt.studyplus.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class StudyQuestionPageVO {
    private int total;
    private int offset;
    private List<StudyQuestionItemVO> items;
}
