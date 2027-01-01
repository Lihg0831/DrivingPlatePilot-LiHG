package com.jiakao.ydt.studyplus.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class StudyMnemonicVO {
    private Long questionId;
    private String mnemonic;
    private String source;
}
