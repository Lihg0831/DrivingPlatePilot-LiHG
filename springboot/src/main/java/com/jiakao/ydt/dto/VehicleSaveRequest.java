package com.jiakao.ydt.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;

/**
 * 教练车资产新增/编辑请求（包 2 §5.3）。
 */
@Data
public class VehicleSaveRequest {
    /** 管理员新增时指定所属驾校 ID */
    private Long schoolId;

    @NotBlank
    @Size(max = 24)
    private String plateNo;

    @Size(max = 64)
    private String modelName;

    /** C1 / C2 */
    @NotBlank
    private String transmissionType;

    /** 可选默认绑定教练 ID */
    private Long coachId;

    /** AVAILABLE / MAINTENANCE / RETIRED */
    private String status;

    private LocalDate inspectionExpireDate;

    private LocalDate insuranceExpireDate;

    @Size(max = 255)
    private String remark;
}
