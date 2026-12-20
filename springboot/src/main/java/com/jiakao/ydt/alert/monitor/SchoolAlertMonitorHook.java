package com.jiakao.ydt.alert.monitor;

/**
 * 驾校端教练质量监测扩展钩子（Package 4 实现并自动注入，避免 Package 3/4 跨包耦合）。
 */
public interface SchoolAlertMonitorHook {

    /** 评价提交、真实考试录入或学员分配变更后触发单教练即时监测。 */
    void onCoachEvent(Long schoolId, Long coachId, String triggerType);

    /** 定时巡检周期内触发全驾校教练质量扫描（生源不足/超负荷/长期无培训/学员停滞等）。 */
    void runScheduledScan();
}
