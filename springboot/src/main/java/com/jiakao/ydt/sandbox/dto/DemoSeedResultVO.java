package com.jiakao.ydt.sandbox.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DemoSeedResultVO {
    private int schoolsScanned;
    private int schoolsSeeded;
    private int packagesCreated;
    private int templatesCreated;
    private int evalRunsCreated;
    private int auditLogsCreated;
    private String message;
}
