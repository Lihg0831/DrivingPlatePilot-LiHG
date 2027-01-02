package com.jiakao.ydt.insurance.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("biz_pass_rate_snapshot")
public class BizPassRateSnapshot {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long studentId;
    private String subject;
    private BigDecimal predictedRate;
    private String confidenceLevel;
    private BigDecimal dataCompleteness;
    private String riskLevel;
    private String factorsJson;
    private Integer actualPassed;
    private Long examRegId;
    private LocalDateTime snapshotTime;
}
