package com.jiakao.ydt.ocr.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.ocr.dto.OcrAuditCompareVO;
import com.jiakao.ydt.ocr.dto.OcrRecognizeRequest;
import com.jiakao.ydt.ocr.dto.OcrRecognizeVO;
import com.jiakao.ydt.ocr.service.OcrService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 证件 OCR 自动识别与审核差异比对端点（FEAT-02）。
 */
@RestController
@RequiredArgsConstructor
public class OcrController {

    private final OcrService ocrService;

    /**
     * 触发证件 OCR 识别：内部强制校验登录态归属或合法 onboardingBindToken，
     * 单用户 / 单入驻会话每分钟 &lt;= 6 次。
     */
    @PostMapping("/ocr/recognize")
    public R<OcrRecognizeVO> recognize(
            @Valid @RequestBody OcrRecognizeRequest req,
            HttpServletRequest httpRequest) {
        SecurityUser currentUser = SecurityUtils.currentUser();
        return R.ok(ocrService.recognize(req, currentUser, httpRequest));
    }

    /**
     * 驾校/平台管理员入驻或招生证件审核差异比对视图。
     */
    @GetMapping("/admin/ocr/compare")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<OcrAuditCompareVO> compare(
            @RequestParam String targetType,
            @RequestParam Long targetId) {
        SecurityUser actor = SecurityUtils.requireUser();
        return R.ok(ocrService.compareForAudit(actor, targetType, targetId));
    }
}
