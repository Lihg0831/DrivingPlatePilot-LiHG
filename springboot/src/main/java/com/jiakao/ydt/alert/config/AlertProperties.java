package com.jiakao.ydt.alert.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 站内实时提醒中心与确定性监测引擎配置（Package 3 & Package 4）。
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "app.alerts")
public class AlertProperties {

    private boolean enabled = true;
    /** 定时巡检开关：Java 默认 false 保护单测纯净，application.yml 生产默认 true。 */
    private boolean scheduledScanEnabled = false;
    private int manualRemindThrottleMinutes = 10;
    private int defaultCooldownHours = 24;
    private Thresholds thresholds = new Thresholds();

    @Getter
    @Setter
    public static class Thresholds {
        // Coach -> Student rules
        private int repeatExamAttemptsThreshold = 3;
        private int repeatExamFailsThreshold = 2;
        private int preExamDaysWindow = 7;
        private int mockHighAvgThreshold = 70;
        private int mockHighLatestThreshold = 60;
        private int mockMediumAvgThreshold = 85;
        private int mockMediumLatestThreshold = 90;
        private int stalledMediumDays = 14;
        private int stalledHighDays = 30;
        private int coachMonitorMockWindowDays = 90;

        // School -> Coach rules (used in Package 4 & shared alert monitor)
        private double coachHighRatingThreshold = 3.5;
        private double coachMediumRatingThreshold = 4.0;
        private int coachHighLowStarCount = 2;
        private int coachLowStudentsMediumMax = 2;
        private int coachOverloadMediumMin = 12;
        private int coachOverloadHighMin = 18;
        private int coachStalledStudentsMin = 3;
        private double coachStalledRatioMin = 0.40;
        private int coachRepeatStudentsHighMin = 2;
    }
}
