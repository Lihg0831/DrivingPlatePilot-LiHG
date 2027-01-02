package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.ocr.service.OcrService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 招生管理
 */
@RestController
@RequestMapping("/enrollments")
public class EnrollmentController {

    private final BizEnrollmentMapper enrollmentMapper;
    private final PiiCryptoService piiCryptoService;
    private final OcrService ocrService;

    @Autowired
    public EnrollmentController(
            BizEnrollmentMapper enrollmentMapper,
            ObjectProvider<PiiCryptoService> piiCryptoServiceProvider,
            ObjectProvider<OcrService> ocrServiceProvider) {
        this(enrollmentMapper,
                piiCryptoServiceProvider != null ? piiCryptoServiceProvider.getIfAvailable() : null,
                ocrServiceProvider != null ? ocrServiceProvider.getIfAvailable() : null);
    }

    public EnrollmentController(BizEnrollmentMapper enrollmentMapper) {
        this(enrollmentMapper, (PiiCryptoService) null, (OcrService) null);
    }

    public EnrollmentController(BizEnrollmentMapper enrollmentMapper, PiiCryptoService piiCryptoService) {
        this(enrollmentMapper, piiCryptoService, null);
    }

    public EnrollmentController(
            BizEnrollmentMapper enrollmentMapper,
            PiiCryptoService piiCryptoService,
            OcrService ocrService) {
        this.enrollmentMapper = enrollmentMapper;
        this.piiCryptoService = piiCryptoService;
        this.ocrService = ocrService;
    }

    private static final Set<String> ENROLL_STATUS_SET = Set.of("PENDING", "APPROVED", "REJECTED");

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Page<BizEnrollment>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String status) {
        SecurityUser u = SecurityUtils.requireUser();
        LambdaQueryWrapper<BizEnrollment> q = new LambdaQueryWrapper<>();
        if (Roles.SCHOOL.equals(u.getRoleCode()) && u.getSchoolId() != null) {
            q.eq(BizEnrollment::getSchoolId, u.getSchoolId());
        }
        if (status != null && !status.isBlank()) {
            q.eq(BizEnrollment::getStatus, status);
        }
        q.orderByDesc(BizEnrollment::getId);
        Page<BizEnrollment> page = enrollmentMapper.selectPage(new Page<>(current, size), q);
        if (page != null && page.getRecords() != null) {
            PiiCryptoService crypto = effectivePiiCrypto();
            for (BizEnrollment row : page.getRecords()) {
                if (row != null) {
                    String masked = crypto.resolveMasked(row.getIdCardMasked(), row.getIdCard());
                    row.setIdCardMasked(masked);
                    row.setIdCard(masked);
                }
            }
        }
        return R.ok(page);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @Transactional(rollbackFor = Exception.class)
    public R<Void> create(@Valid @RequestBody EnrollBody body) {
        SecurityUser u = SecurityUtils.requireUser();
        Long schoolId = Roles.ADMIN.equals(u.getRoleCode()) ? body.getSchoolId() : u.getSchoolId();
        if (schoolId == null) {
            throw new BusinessException("请指定驾校");
        }
        if (Roles.SCHOOL.equals(u.getRoleCode()) && u.getSchoolId() != null && !u.getSchoolId().equals(schoolId)) {
            throw new BusinessException("无权限");
        }
        Set<Long> submittedMediaFileIds = new LinkedHashSet<>();
        if (body.getIdCardFileId() != null) {
            submittedMediaFileIds.add(body.getIdCardFileId());
        }
        if (body.getMedicalCertFileId() != null) {
            submittedMediaFileIds.add(body.getMedicalCertFileId());
        }
        if (body.getOcrTaskId() != null) {
            if (ocrService == null) {
                throw new BusinessException(503, "OCR 服务暂不可用");
            }
            ocrService.validateSubmissionOcrTask(
                    u, body.getOcrTaskId(), "ID_CARD_FRONT", body.getIdCardFileId(), submittedMediaFileIds);
        }

        BizEnrollment e = new BizEnrollment();
        e.setSchoolId(schoolId);
        e.setApplicantName(body.getApplicantName());
        e.setPhone(body.getPhone());
        if (body.getIdCard() != null && !body.getIdCard().isBlank()) {
            PiiCryptoService.ProtectedIdCard protectedId =
                    effectivePiiCrypto().protectIdCard(body.getIdCard(), PiiCryptoService.AAD_ENROLLMENT);
            e.setIdCard(protectedId.masked());
            e.setIdCardMasked(protectedId.masked());
            e.setIdCardCipher(protectedId.cipher());
            e.setIdCardHash(protectedId.hash());
        }
        if (body.getIdCardFileId() != null) {
            e.setIdCardFileId(body.getIdCardFileId());
        }
        if (body.getMedicalCertFileId() != null) {
            e.setMedicalCertFileId(body.getMedicalCertFileId());
        }
        if (body.getOcrTaskId() != null) {
            e.setOcrTaskId(body.getOcrTaskId());
        }
        e.setSource(body.getSource());
        e.setStatus("PENDING");
        e.setRemark(body.getRemark());
        enrollmentMapper.insert(e);
        if (ocrService != null) {
            if (body.getIdCardFileId() != null || body.getMedicalCertFileId() != null) {
                ocrService.bindEnrollmentDocuments(u, e.getId(), body.getIdCardFileId(), body.getMedicalCertFileId());
            }
            if (body.getOcrTaskId() != null) {
                java.util.Map<String, String> submitted = new java.util.LinkedHashMap<>();
                submitted.put("name", body.getApplicantName());
                if (body.getIdCard() != null && !body.getIdCard().isBlank()) {
                    submitted.put("idCardNo", body.getIdCard());
                }
                ocrService.recordSubmissionDiff(
                        u, body.getOcrTaskId(), "ID_CARD_FRONT", body.getIdCardFileId(), submittedMediaFileIds, submitted);
            }
        }
        return R.ok();
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Void> updateStatus(@PathVariable Long id, @RequestParam String status) {
        BizEnrollment e = enrollmentMapper.selectById(id);
        if (e == null) {
            throw new BusinessException("记录不存在");
        }
        assertSchoolRow(e.getSchoolId());
        String targetStatus = normalizeStatus(status);
        if (!ENROLL_STATUS_SET.contains(targetStatus)) {
            throw new BusinessException("非法状态");
        }
        String currentStatus = normalizeStatus(e.getStatus());
        if (currentStatus.equals(targetStatus)) {
            throw new BusinessException("状态已更新，无需重复操作");
        }
        if (!isAllowedEnrollTransition(currentStatus, targetStatus)) {
            throw new BusinessException("非法状态流转");
        }
        e.setStatus(targetStatus);
        e.setHandlerUserId(SecurityUtils.requireUser().getId());
        enrollmentMapper.updateById(e);
        return R.ok();
    }

    private String normalizeStatus(String status) {
        if (status == null) {
            return "";
        }
        return status.trim().toUpperCase();
    }

    private boolean isAllowedEnrollTransition(String from, String to) {
        if ("PENDING".equals(from)) {
            return "APPROVED".equals(to) || "REJECTED".equals(to);
        }
        return false;
    }

    private void assertSchoolRow(Long schoolId) {
        SecurityUser u = SecurityUtils.requireUser();
        if (Roles.SCHOOL.equals(u.getRoleCode()) && u.getSchoolId() != null && !u.getSchoolId().equals(schoolId)) {
            throw new BusinessException("无权限");
        }
    }

    private PiiCryptoService effectivePiiCrypto() {
        return piiCryptoService != null ? piiCryptoService : PiiCryptoService.noKeyFallback();
    }

    @Data
    public static class EnrollBody {
        private Long schoolId;
        @NotBlank(message = "姓名不能为空") private String applicantName;
        @NotBlank(message = "手机号不能为空") private String phone;
        private String idCard;
        private String source;
        private String remark;
        private Long idCardFileId;
        private Long medicalCertFileId;
        private Long ocrTaskId;
    }
}
