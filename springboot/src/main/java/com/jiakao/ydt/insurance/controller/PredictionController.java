package com.jiakao.ydt.insurance.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.insurance.dto.PassRateCalibrationVO;
import com.jiakao.ydt.insurance.dto.PassRatePredictionVO;
import com.jiakao.ydt.insurance.service.PassRatePredictionService;
import com.jiakao.ydt.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 确定性可解释驾考通过率预测与管理员校准接口（FEAT-03）。
 */
@RestController
@RequestMapping("/prediction")
@RequiredArgsConstructor
public class PredictionController {

    private final PassRatePredictionService predictionService;

    @GetMapping("/my")
    @PreAuthorize("hasRole('STUDENT')")
    public R<PassRatePredictionVO> myPrediction(@RequestParam(required = false) String subject) {
        return R.ok(predictionService.predictMy(SecurityUtils.requireUser(), subject));
    }

    @GetMapping("/students/{studentId}")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH','STUDENT')")
    public R<PassRatePredictionVO> studentPrediction(
            @PathVariable Long studentId,
            @RequestParam(required = false) String subject) {
        return R.ok(predictionService.predictForStudent(SecurityUtils.requireUser(), studentId, subject));
    }

    @GetMapping("/admin/calibration")
    @PreAuthorize("hasRole('ADMIN')")
    public R<PassRateCalibrationVO> adminCalibration() {
        return R.ok(predictionService.getAdminCalibration(SecurityUtils.requireUser()));
    }
}
