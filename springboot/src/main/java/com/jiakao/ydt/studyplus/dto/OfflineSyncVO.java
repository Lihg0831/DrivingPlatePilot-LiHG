package com.jiakao.ydt.studyplus.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class OfflineSyncVO {
    private int syncedWrongCount;
    private int ignoredCount;
    private int totalStreak;
}
