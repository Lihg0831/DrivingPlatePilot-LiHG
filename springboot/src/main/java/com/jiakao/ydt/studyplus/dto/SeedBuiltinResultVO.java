package com.jiakao.ydt.studyplus.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SeedBuiltinResultVO {
    private int insertedCount;
    private int skippedCount;
    private int totalSeeds;
}
