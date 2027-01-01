package com.jiakao.ydt.studyplus.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class StudyQuestionItemVO {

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
    private String answer;
    private String analysis;
    private String imageUrl;
    private String chapter;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String licenseTypes;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String regionCode;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String specialTopic;

    private String mnemonicHint;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Boolean redactedBySimulation;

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
