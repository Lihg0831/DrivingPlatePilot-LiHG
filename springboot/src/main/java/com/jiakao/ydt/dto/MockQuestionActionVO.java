package com.jiakao.ydt.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class MockQuestionActionVO {
    private Long questionId;
    private boolean favorite;
    private boolean marked;
}
