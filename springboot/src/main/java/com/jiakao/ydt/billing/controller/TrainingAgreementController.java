package com.jiakao.ydt.billing.controller;

import com.jiakao.ydt.billing.dto.AgreementTemplateSaveRequest;
import com.jiakao.ydt.billing.dto.TrainingAgreementVO;
import com.jiakao.ydt.billing.entity.BizAgreementTemplate;
import com.jiakao.ydt.billing.service.TrainingAgreementService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.audit.AuditLog;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 电子培训协议模板管理、不可变快照查看与安全附件下载控制器（包 3 §4.2 / §5）。
 */
@RestController
@RequiredArgsConstructor
public class TrainingAgreementController {

    private static final MediaType TEXT_HTML_UTF8 = new MediaType("text", "html", StandardCharsets.UTF_8);

    private final TrainingAgreementService agreementService;

    @GetMapping("/agreements/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','STUDENT')")
    public R<TrainingAgreementVO> getAgreement(@PathVariable Long id) {
        return R.ok(agreementService.getAgreement(SecurityUtils.requireUser(), id));
    }

    @GetMapping("/agreements/{id}/archive")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','STUDENT')")
    public ResponseEntity<byte[]> downloadArchive(@PathVariable Long id) {
        TrainingAgreementService.ArchiveDownload download =
                agreementService.downloadArchive(SecurityUtils.requireUser(), id);
        String safeNo = download.agreementNo() == null
                ? String.valueOf(id)
                : download.agreementNo().replaceAll("[^A-Za-z0-9_-]", "");
        String filename = "agreement-" + safeNo + ".html";

        return ResponseEntity.ok()
                .contentType(TEXT_HTML_UTF8)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore().mustRevalidate())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .contentLength(download.content().length)
                .body(download.content());
    }

    @GetMapping("/billing/agreement-templates")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<List<BizAgreementTemplate>> listTemplates(@RequestParam(required = false) Long schoolId) {
        return R.ok(agreementService.listTemplates(SecurityUtils.requireUser(), schoolId));
    }

    @PostMapping("/billing/agreement-templates")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @AuditLog(
            module = "BILLING",
            action = "AGREEMENT_TEMPLATE_CREATE",
            resourceType = "AGREEMENT_TEMPLATE",
            resourceIdSpel = "#result?.data?.id",
            summarySpel = "'创建电子协议模板: ' + (#req?.title ?: '')")
    public R<BizAgreementTemplate> createTemplate(@Valid @RequestBody AgreementTemplateSaveRequest req) {
        return R.ok(agreementService.createTemplate(SecurityUtils.requireUser(), req));
    }

    @PutMapping("/billing/agreement-templates/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @AuditLog(
            module = "BILLING",
            action = "AGREEMENT_TEMPLATE_UPDATE",
            resourceType = "AGREEMENT_TEMPLATE",
            resourceIdSpel = "#id",
            summarySpel = "'更新电子协议模板 #' + #id")
    public R<BizAgreementTemplate> updateTemplate(
            @PathVariable Long id,
            @Valid @RequestBody AgreementTemplateSaveRequest req) {
        return R.ok(agreementService.updateTemplate(SecurityUtils.requireUser(), id, req));
    }
}
