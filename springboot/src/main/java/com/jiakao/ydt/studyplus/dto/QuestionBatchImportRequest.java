package com.jiakao.ydt.studyplus.dto;

import com.jiakao.ydt.entity.BizQuestion;
import lombok.Data;

import java.util.List;

@Data
public class QuestionBatchImportRequest {
    /** JSON or CSV */
    private String format = "JSON";
    private List<BizQuestion> items;
    private String csvContent;
}
