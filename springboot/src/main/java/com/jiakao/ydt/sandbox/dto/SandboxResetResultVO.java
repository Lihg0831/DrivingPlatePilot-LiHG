package com.jiakao.ydt.sandbox.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SandboxResetResultVO {
    private boolean reset;
    private int clearedTables;
    private int preservedQuestionCount;
    private int seededUsers;
    private int seededSchools;
    private int seededCoaches;
    private int seededStudents;
    private long durationMs;
    private String message;
}
