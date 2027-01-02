package com.jiakao.ydt.compliance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.compliance.config.ComplianceProperties;
import com.jiakao.ydt.compliance.dto.ConsentLogVO;
import com.jiakao.ydt.compliance.dto.ConsentStatusVO;
import com.jiakao.ydt.compliance.dto.ConsentSubmitRequest;
import com.jiakao.ydt.compliance.dto.LegalDocumentVO;
import com.jiakao.ydt.compliance.entity.SysLegalDocument;
import com.jiakao.ydt.compliance.entity.SysUserConsentLog;
import com.jiakao.ydt.compliance.mapper.SysUserConsentLogMapper;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.auth.RefreshTokenService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLSyntaxErrorException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * PIPL 合规中心 — 用户明示同意与不可篡改流水服务（FEAT-04）。
 */
@Service
public class ConsentService {

    private static final Logger log = LoggerFactory.getLogger(ConsentService.class);

    public static final String ACTION_ACCEPT = "ACCEPT";
    public static final String ACTION_WITHDRAW = "WITHDRAW";

    private final LegalDocumentService legalDocumentService;
    private final SysUserConsentLogMapper consentLogMapper;
    private final ComplianceProperties complianceProperties;
    private final Clock clock;

    @Autowired
    public ConsentService(
            LegalDocumentService legalDocumentService,
            SysUserConsentLogMapper consentLogMapper,
            ComplianceProperties complianceProperties) {
        this(legalDocumentService, consentLogMapper, complianceProperties,
                Clock.system(LegalDocumentService.SHANGHAI_ZONE));
    }

    public ConsentService(
            LegalDocumentService legalDocumentService,
            SysUserConsentLogMapper consentLogMapper,
            ComplianceProperties complianceProperties,
            Clock clock) {
        this.legalDocumentService = Objects.requireNonNull(legalDocumentService, "legalDocumentService");
        this.consentLogMapper = Objects.requireNonNull(consentLogMapper, "consentLogMapper");
        this.complianceProperties = complianceProperties == null ? new ComplianceProperties() : complianceProperties;
        this.clock = clock == null ? Clock.system(LegalDocumentService.SHANGHAI_ZONE) : clock;
    }

    public ConsentStatusVO getConsentStatus(Long userId) {
        if (userId == null) {
            throw new BusinessException(401, "未登录");
        }
        boolean seededInDb = legalDocumentService.hasAnyDbDocument();
        List<LegalDocumentVO> currentDocs = legalDocumentService.getCurrentDocuments();
        List<LegalDocumentVO> requiredDocs = resolveRequiredMajorDocs(currentDocs);
        List<SysUserConsentLog> userLogs = loadUserLogs(userId);
        Map<String, String> latestActionByDocVer = resolveLatestActions(userLogs);

        List<LegalDocumentVO> pendingDocs = new ArrayList<>();
        for (LegalDocumentVO doc : requiredDocs) {
            String key = docVersionKey(doc.docType(), doc.version());
            if (!ACTION_ACCEPT.equals(latestActionByDocVer.get(key))) {
                pendingDocs.add(doc);
            }
        }

        List<ConsentLogVO> recentLogs = toRecentLogVOs(userLogs, 20);
        return new ConsentStatusVO(
                complianceProperties.isEnforceConsentGate(),
                seededInDb,
                !pendingDocs.isEmpty(),
                pendingDocs,
                currentDocs,
                recentLogs
        );
    }

    public boolean hasPendingMajorConsent(Long userId) {
        if (userId == null || !complianceProperties.isEnforceConsentGate()) {
            return false;
        }
        List<LegalDocumentVO> requiredDocs;
        if (complianceProperties.isRequireWhenSeededOnly()) {
            final List<SysLegalDocument> majorDbDocs;
            try {
                majorDbDocs = legalDocumentService.listCurrentDbMajorDocuments();
            } catch (RuntimeException ex) {
                if (isTableMissingOrMockDataSourceException(ex)) {
                    log.warn("Skipping PIPL consent gate because sys_legal_document query failed in seeded-only mode: {}",
                            ex.getMessage());
                    return false;
                }
                throw ex;
            }
            if (majorDbDocs == null || majorDbDocs.isEmpty()) {
                return false;
            }
            requiredDocs = new ArrayList<>(majorDbDocs.size());
            for (SysLegalDocument entity : majorDbDocs) {
                requiredDocs.add(LegalDocumentService.toVO(entity, false));
            }
        } else {
            List<LegalDocumentVO> currentDocs = legalDocumentService.getCurrentDocuments();
            requiredDocs = resolveRequiredMajorDocs(currentDocs);
            if (requiredDocs.isEmpty()) {
                return false;
            }
        }
        List<SysUserConsentLog> userLogs = loadUserLogs(userId);
        Map<String, String> latestActionByDocVer = resolveLatestActions(userLogs);
        for (LegalDocumentVO doc : requiredDocs) {
            if (!ACTION_ACCEPT.equals(latestActionByDocVer.get(docVersionKey(doc.docType(), doc.version())))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTableMissingOrMockDataSourceException(Throwable ex) {
        Throwable cur = ex;
        int depth = 0;
        while (cur != null && depth++ < 16) {
            if (cur instanceof SQLSyntaxErrorException || cur instanceof NullPointerException) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    @AuditLog(
            module = "COMPLIANCE",
            action = "CONSENT_SUBMIT",
            resourceType = "USER_CONSENT",
            resourceIdSpel = "#userId",
            summary = "记录用户隐私政策与服务协议明示同意/撤回流水")
    @Transactional(rollbackFor = Exception.class)
    public ConsentStatusVO submitConsent(
            Long userId,
            ConsentSubmitRequest req,
            String clientIp,
            String userAgent) {
        if (userId == null) {
            throw new BusinessException(401, "未登录");
        }
        if (req == null || req.getItems() == null || req.getItems().isEmpty()) {
            throw new BusinessException(400, "请勾选需要确认的合规协议");
        }

        String ipHash = hashClientIp(clientIp);
        String uaSummary = sanitizeUa(userAgent);
        LocalDateTime now = LocalDateTime.now(clock);

        for (ConsentSubmitRequest.ConsentItem item : req.getItems()) {
            if (item == null) {
                continue;
            }
            String docType = LegalDocumentService.normalizeAndValidateDocType(item.getDocType());
            String version = item.getVersion() == null ? "" : item.getVersion().trim();
            if (version.isEmpty()) {
                throw new BusinessException(400, "协议版本号不能为空");
            }
            String action = normalizeAction(item.getAction());

            SysUserConsentLog row = new SysUserConsentLog();
            row.setUserId(userId);
            row.setDocType(docType);
            row.setVersion(version);
            row.setAction(action);
            row.setIpHash(ipHash);
            row.setUaSummary(uaSummary);
            row.setCreatedAt(now);
            consentLogMapper.insert(row);
        }

        return getConsentStatus(userId);
    }

    public List<ConsentLogVO> listUserConsents(Long userId) {
        if (userId == null) {
            throw new BusinessException(401, "未登录");
        }
        return toRecentLogVOs(loadUserLogs(userId), 100);
    }

    private List<LegalDocumentVO> resolveRequiredMajorDocs(List<LegalDocumentVO> currentDocs) {
        List<SysLegalDocument> majorDbDocs = legalDocumentService.listCurrentDbMajorDocuments();
        if (!majorDbDocs.isEmpty()) {
            List<LegalDocumentVO> out = new ArrayList<>(majorDbDocs.size());
            for (SysLegalDocument entity : majorDbDocs) {
                out.add(LegalDocumentService.toVO(entity, false));
            }
            return out;
        }
        if (complianceProperties.isRequireWhenSeededOnly()) {
            return List.of();
        }
        List<LegalDocumentVO> fallbackRequired = new ArrayList<>();
        for (LegalDocumentVO doc : currentDocs) {
            if (doc.isMajor()) {
                fallbackRequired.add(doc);
            }
        }
        return fallbackRequired;
    }

    private List<SysUserConsentLog> loadUserLogs(Long userId) {
        List<SysUserConsentLog> logs = consentLogMapper.selectList(
                new LambdaQueryWrapper<SysUserConsentLog>()
                        .eq(SysUserConsentLog::getUserId, userId)
                        .orderByAsc(SysUserConsentLog::getCreatedAt)
                        .orderByAsc(SysUserConsentLog::getId));
        return logs == null ? List.of() : logs;
    }

    private static Map<String, String> resolveLatestActions(List<SysUserConsentLog> userLogs) {
        Map<String, String> latest = new LinkedHashMap<>();
        for (SysUserConsentLog row : userLogs) {
            if (row == null || row.getDocType() == null || row.getVersion() == null) {
                continue;
            }
            latest.put(docVersionKey(row.getDocType(), row.getVersion()),
                    row.getAction() == null ? "" : row.getAction().trim().toUpperCase(Locale.ROOT));
        }
        return latest;
    }

    private static List<ConsentLogVO> toRecentLogVOs(List<SysUserConsentLog> ascLogs, int limit) {
        if (ascLogs.isEmpty()) {
            return List.of();
        }
        List<SysUserConsentLog> reversed = new ArrayList<>(ascLogs);
        Collections.reverse(reversed);
        int cap = Math.min(limit, reversed.size());
        List<ConsentLogVO> out = new ArrayList<>(cap);
        for (int i = 0; i < cap; i++) {
            SysUserConsentLog row = reversed.get(i);
            out.add(new ConsentLogVO(
                    row.getId(),
                    row.getDocType(),
                    row.getVersion(),
                    row.getAction(),
                    row.getIpHash(),
                    row.getUaSummary(),
                    row.getCreatedAt()
            ));
        }
        return out;
    }

    private static String docVersionKey(String docType, String version) {
        return LegalDocumentService.normalizeDocType(docType) + "|" + (version == null ? "" : version.trim());
    }

    private static String normalizeAction(String raw) {
        String action = (raw == null || raw.isBlank()) ? ACTION_ACCEPT : raw.trim().toUpperCase(Locale.ROOT);
        if (!ACTION_ACCEPT.equals(action) && !ACTION_WITHDRAW.equals(action)) {
            throw new BusinessException(400, "不支持的协议确认动作，仅支持 ACCEPT 或 WITHDRAW");
        }
        return action;
    }

    public static String hashClientIp(String clientIp) {
        String ip = (clientIp == null || clientIp.isBlank()) ? "unknown" : clientIp.trim();
        return RefreshTokenService.sha256Hex("ydt:compliance:ip:v1|" + ip);
    }

    public static String sanitizeUa(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return null;
        }
        String cleaned = userAgent.replaceAll("[\\p{Cntrl}]", " ").trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        return cleaned.length() <= 255 ? cleaned : cleaned.substring(0, 255);
    }
}
