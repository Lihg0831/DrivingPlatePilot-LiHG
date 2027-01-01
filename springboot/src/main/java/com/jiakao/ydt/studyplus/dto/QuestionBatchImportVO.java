package com.jiakao.ydt.studyplus.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class QuestionBatchImportVO {
    private int importedCount;
    private int skippedCount;
}
