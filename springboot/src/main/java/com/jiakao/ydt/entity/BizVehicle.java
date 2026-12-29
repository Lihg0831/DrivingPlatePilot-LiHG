package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 教练车资产台账（包 2 §2.1 / §5.3）。
 */
@Data
@TableName("biz_vehicle")
public class BizVehicle {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long schoolId;
    private String plateNo;
    private String modelName;
    /** C1 / C2 */
    private String transmissionType;
    private Long coachId;
    /** AVAILABLE / MAINTENANCE / RETIRED */
    private String status;
    private LocalDate inspectionExpireDate;
    private LocalDate insuranceExpireDate;
    private String remark;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
