package com.jiakao.ydt.compliance.controller;

import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.compliance.config.ComplianceProperties;
import com.jiakao.ydt.compliance.dto.AccountDeletionRequest;
import com.jiakao.ydt.compliance.dto.AccountDeletionStatusVO;
import com.jiakao.ydt.compliance.dto.ComplianceSiteInfoVO;
import com.jiakao.ydt.compliance.dto.ConsentLogVO;
import com.jiakao.ydt.compliance.dto.ConsentStatusVO;
import com.jiakao.ydt.compliance.dto.ConsentSubmitRequest;
import com.jiakao.ydt.compliance.dto.DataExportTaskVO;
import com.jiakao.ydt.compliance.dto.DeletionSendCodeRequest;
import com.jiakao.ydt.compliance.dto.DeletionSendCodeVO;
import com.jiakao.ydt.compliance.dto.LegalDocumentPublishRequest;
import com.jiakao.ydt.compliance.dto.LegalDocumentVO;
import com.jiakao.ydt.compliance.service.AccountDeletionService;
import com.jiakao.ydt.compliance.service.ConsentService;
import com.jiakao.ydt.compliance.service.DataExportService;
import com.jiakao.ydt.compliance.service.LegalDocumentService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * PIPL 合规中心统一控制器（FEAT-04）。
 * <p>严格遵循 OPT-02：禁止直注任何 Mapper，全部委派 Service 层。</p>
 */
@RestController
@RequestMapping("/compliance")
@RequiredArgsConstructor
public class ComplianceController {

    private final LegalDocumentService legalDocumentService;
    private final ConsentService consentService;
    private final DataExportService dataExportService;
    private final AccountDeletionService accountDeletionService;
    private final ComplianceProperties complianceProperties;

    @GetMapping("/documents/current")
    public R<List<LegalDocumentVO>> getCurrentDocuments(@RequestParam(required = false) String docType) {
        if (docType != null && !docType.isBlank()) {
            return R.ok(List.of(legalDocumentService.getCurrentDocumentByType(docType)));
        }
        return R.ok(legalDocumentService.getCurrentDocuments());
    }

    @GetMapping("/site-info")
    public R<ComplianceSiteInfoVO> getSiteInfo() {
        String icp = complianceProperties.getIcpBeianNo() == null
                ? "" : complianceProperties.getIcpBeianNo().trim();
        String ps = complianceProperties.getPublicSecurityBeianNo() == null
                ? "" : complianceProperties.getPublicSecurityBeianNo().trim();
        return R.ok(new ComplianceSiteInfoVO(icp, ps));
    }

    @GetMapping("/admin/documents")
    @PreAuthorize("hasRole('ADMIN')")
    public R<List<LegalDocumentVO>> listAdminDocuments() {
        return R.ok(legalDocumentService.listAllDocuments());
    }

    @PostMapping("/admin/documents")
    @PreAuthorize("hasRole('ADMIN')")
    public R<LegalDocumentVO> publishDocument(@Valid @RequestBody LegalDocumentPublishRequest req) {
        SecurityUser admin = SecurityUtils.requireUser();
        return R.ok(legalDocumentService.publishDocument(admin.getId(), req));
    }

    @GetMapping("/consent/status")
    @PreAuthorize("isAuthenticated()")
    public R<ConsentStatusVO> getConsentStatus() {
        SecurityUser user = SecurityUtils.requireUser();
        return R.ok(consentService.getConsentStatus(user.getId()));
    }

    @GetMapping("/consent/logs")
    @PreAuthorize("isAuthenticated()")
    public R<List<ConsentLogVO>> getConsentLogs() {
        SecurityUser user = SecurityUtils.requireUser();
        return R.ok(consentService.listUserConsents(user.getId()));
    }

    @PostMapping("/consent")
    @PreAuthorize("isAuthenticated()")
    public R<ConsentStatusVO> submitConsent(
            @Valid @RequestBody ConsentSubmitRequest req,
            HttpServletRequest httpRequest) {
        SecurityUser user = SecurityUtils.requireUser();
        String clientIp = ChatIdentityResolver.extractClientIp(httpRequest);
        String ua = httpRequest.getHeader("User-Agent");
        return R.ok(consentService.submitConsent(user.getId(), req, clientIp, ua));
    }

    @PostMapping("/export")
    @PreAuthorize("isAuthenticated()")
    public R<DataExportTaskVO> createExport() {
        SecurityUser user = SecurityUtils.requireUser();
        return R.ok(dataExportService.exportMyData(user.getId()));
    }

    @GetMapping("/export/latest")
    @PreAuthorize("isAuthenticated()")
    public R<DataExportTaskVO> getLatestExport() {
        SecurityUser user = SecurityUtils.requireUser();
        return R.ok(dataExportService.getLatestExport(user.getId()));
    }

    @PostMapping("/deletion/send-code")
    @PreAuthorize("isAuthenticated()")
    public R<DeletionSendCodeVO> sendDeletionCode(
            @Valid @RequestBody DeletionSendCodeRequest req,
            HttpServletRequest httpRequest) {
        SecurityUser user = SecurityUtils.requireUser();
        String clientIp = ChatIdentityResolver.extractClientIp(httpRequest);
        return R.ok(accountDeletionService.sendDeletionCode(user.getId(), req, clientIp));
    }

    @PostMapping("/deletion/request")
    @PreAuthorize("isAuthenticated()")
    public R<AccountDeletionStatusVO> requestDeletion(@Valid @RequestBody AccountDeletionRequest req) {
        SecurityUser user = SecurityUtils.requireUser();
        return R.ok(accountDeletionService.requestDeletion(user.getId(), req));
    }

    @PostMapping("/deletion/cancel")
    @PreAuthorize("isAuthenticated()")
    public R<AccountDeletionStatusVO> cancelDeletion() {
        SecurityUser user = SecurityUtils.requireUser();
        return R.ok(accountDeletionService.cancelDeletion(user.getId()));
    }

    @GetMapping("/deletion/status")
    @PreAuthorize("isAuthenticated()")
    public R<AccountDeletionStatusVO> getDeletionStatus() {
        SecurityUser user = SecurityUtils.requireUser();
        return R.ok(accountDeletionService.getDeletionStatus(user.getId()));
    }
}
