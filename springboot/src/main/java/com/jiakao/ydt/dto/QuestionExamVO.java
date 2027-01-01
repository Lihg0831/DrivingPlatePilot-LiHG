package com.jiakao.ydt.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/**
 * 模拟考试题目（不含答案）
 */
@Data
public class QuestionExamVO {
    private Long id;
    private Integer subject;

    @JsonProperty("qType")
    @JsonAlias("qtype")
    private Integer qType;

    private String title;
    private String optionA;
    private String optionB;
    private String optionC;
    private String optionD;
    private String imageUrl;
    private String chapter;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String licenseTypes;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String regionCode;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String specialTopic;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String drillTag;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String drillReason;

    @JsonProperty("qType")
    public Integer getQType() {
        return qType;
    }

    @JsonProperty("qType")
    @JsonAlias("qtype")
    public void setQType(Integer qType) {
        this.qType = qType;
    }
}
