package com.jiakao.ydt.billing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_agreement_template")
public class BizAgreementTemplate {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long schoolId;
    private String title;
    private String version;
    private String contentHtml;
    private String clausesJson;
    private Integer isDefault;
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
