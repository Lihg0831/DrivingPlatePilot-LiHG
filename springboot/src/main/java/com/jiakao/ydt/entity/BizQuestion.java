package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_question")
public class BizQuestion {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 1 科目一 4 科目四 */
    private Integer subject;
    /** 1单选 2判断 3多选 */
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
    /** 适用准驾车型逗号分隔(C1,C2,A,B,D,E,F)；NULL视为通用C1,C2 */
    private String licenseTypes;
    /** 适用地区编码(如HB/BJ/SH/GD)；NULL表示全国通用 */
    private String regionCode;
    /** 专项标识：TRAFFIC_SIGN交通标志/POLICE_GESTURE交警手势 */
    private String specialTopic;
    private LocalDateTime createTime;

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
