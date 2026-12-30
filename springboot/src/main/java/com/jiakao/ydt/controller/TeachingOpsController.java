package com.jiakao.ydt.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.dto.CoachLeaveRequest;
import com.jiakao.ydt.dto.CoachLeaveReviewRequest;
import com.jiakao.ydt.dto.CoachScheduleSlotRequest;
import com.jiakao.ydt.dto.VehicleSaveRequest;
import com.jiakao.ydt.entity.BizCoachLeave;
import com.jiakao.ydt.entity.BizCoachSchedule;
import com.jiakao.ydt.entity.BizVehicle;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.CoachScheduleService;
import com.jiakao.ydt.service.VehicleService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 教务排班、教练请假审批与教练车资产台账接口（包 2 §5.2 / §5.3）。
 */
@RestController
@RequestMapping("/teaching-ops")
@RequiredArgsConstructor
public class TeachingOpsController {

    private final CoachScheduleService coachScheduleService;
    private final VehicleService vehicleService;

    @GetMapping("/schedules")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH','STUDENT')")
    public R<List<BizCoachSchedule>> listSchedules(@RequestParam(required = false) Long coachId) {
        return R.ok(coachScheduleService.listSchedules(SecurityUtils.requireUser(), coachId));
    }

    @PutMapping("/schedules")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH')")
    public R<List<BizCoachSchedule>> replaceSchedules(
            @RequestParam(required = false) Long coachId,
            @Valid @RequestBody List<CoachScheduleSlotRequest> slots) {
        return R.ok(coachScheduleService.replaceSchedules(SecurityUtils.requireUser(), coachId, slots));
    }

    @GetMapping("/leaves")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH')")
    public R<List<BizCoachLeave>> listLeaves(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long coachId) {
        return R.ok(coachScheduleService.listLeaves(SecurityUtils.requireUser(), status, coachId));
    }

    @PostMapping("/leaves")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH')")
    public R<BizCoachLeave> submitLeave(@Valid @RequestBody CoachLeaveRequest req) {
        return R.ok(coachScheduleService.submitLeave(SecurityUtils.requireUser(), req));
    }

    @PutMapping("/leaves/{id}/review")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<CoachScheduleService.LeaveReviewResult> reviewLeave(
            @PathVariable Long id,
            @Valid @RequestBody CoachLeaveReviewRequest req) {
        return R.ok(coachScheduleService.reviewLeave(SecurityUtils.requireUser(), id, req));
    }

    @PutMapping("/leaves/{id}/cancel")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH')")
    public R<BizCoachLeave> cancelLeave(@PathVariable Long id) {
        return R.ok(coachScheduleService.cancelLeave(SecurityUtils.requireUser(), id));
    }

    @GetMapping("/vehicles")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH','STUDENT')")
    public R<List<BizVehicle>> listVehicles(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String transmissionType,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long schoolId) {
        return R.ok(vehicleService.listVehicles(
                SecurityUtils.requireUser(), status, transmissionType, keyword, schoolId));
    }

    @PostMapping("/vehicles")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<BizVehicle> createVehicle(@Valid @RequestBody VehicleSaveRequest req) {
        return R.ok(vehicleService.createVehicle(SecurityUtils.requireUser(), req));
    }

    @PutMapping("/vehicles/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<BizVehicle> updateVehicle(
            @PathVariable Long id,
            @Valid @RequestBody VehicleSaveRequest req) {
        return R.ok(vehicleService.updateVehicle(SecurityUtils.requireUser(), id, req));
    }

    @PutMapping("/vehicles/{id}/status")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<BizVehicle> updateVehicleStatus(
            @PathVariable Long id,
            @RequestParam String status) {
        return R.ok(vehicleService.updateStatus(SecurityUtils.requireUser(), id, status));
    }

    @DeleteMapping("/vehicles/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Void> deleteVehicle(@PathVariable Long id) {
        vehicleService.deleteVehicle(SecurityUtils.requireUser(), id);
        return R.ok();
    }
}
