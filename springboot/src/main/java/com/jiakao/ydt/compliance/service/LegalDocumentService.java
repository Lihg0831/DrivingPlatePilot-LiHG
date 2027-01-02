package com.jiakao.ydt.compliance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.compliance.dto.LegalDocumentPublishRequest;
import com.jiakao.ydt.compliance.dto.LegalDocumentVO;
import com.jiakao.ydt.compliance.entity.SysLegalDocument;
import com.jiakao.ydt.compliance.mapper.SysLegalDocumentMapper;
import com.jiakao.ydt.security.audit.AuditLog;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * PIPL 合规中心 — 版本化法律协议管理与标准中文兜底服务（FEAT-04）。
 */
@Service
public class LegalDocumentService {

    public static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    public static final String DOC_PRIVACY_POLICY = "PRIVACY_POLICY";
    public static final String DOC_TERMS_OF_SERVICE = "TERMS_OF_SERVICE";
    public static final String DOC_THIRD_PARTY_SHARING = "THIRD_PARTY_SHARING";

    public static final List<String> SUPPORTED_DOC_TYPES = List.of(
            DOC_PRIVACY_POLICY,
            DOC_TERMS_OF_SERVICE,
            DOC_THIRD_PARTY_SHARING
    );
    private static final Set<String> SUPPORTED_DOC_TYPE_SET = Set.copyOf(SUPPORTED_DOC_TYPES);

    private final SysLegalDocumentMapper legalDocumentMapper;
    private final Clock clock;

    @Autowired
    public LegalDocumentService(SysLegalDocumentMapper legalDocumentMapper) {
        this(legalDocumentMapper, Clock.system(SHANGHAI_ZONE));
    }

    public LegalDocumentService(SysLegalDocumentMapper legalDocumentMapper, Clock clock) {
        this.legalDocumentMapper = Objects.requireNonNull(legalDocumentMapper, "legalDocumentMapper");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    public List<LegalDocumentVO> getCurrentDocuments() {
        List<SysLegalDocument> currentRows = legalDocumentMapper.selectList(
                new LambdaQueryWrapper<SysLegalDocument>()
                        .eq(SysLegalDocument::getIsCurrent, 1)
                        .orderByDesc(SysLegalDocument::getEffectiveAt)
                        .orderByDesc(SysLegalDocument::getId));
        Map<String, SysLegalDocument> byType = new LinkedHashMap<>();
        if (currentRows != null) {
            for (SysLegalDocument row : currentRows) {
                if (row != null && row.getDocType() != null) {
                    byType.putIfAbsent(normalizeDocType(row.getDocType()), row);
                }
            }
        }
        List<LegalDocumentVO> out = new ArrayList<>();
        for (String docType : SUPPORTED_DOC_TYPES) {
            SysLegalDocument dbDoc = byType.get(docType);
            if (dbDoc != null) {
                out.add(toVO(dbDoc, false));
            } else {
                out.add(buildFallbackDocument(docType));
            }
        }
        return out;
    }

    public LegalDocumentVO getCurrentDocumentByType(String rawDocType) {
        String docType = normalizeAndValidateDocType(rawDocType);
        return getCurrentDocuments().stream()
                .filter(d -> docType.equals(d.docType()))
                .findFirst()
                .orElseGet(() -> buildFallbackDocument(docType));
    }

    public List<LegalDocumentVO> listAllDocuments() {
        List<SysLegalDocument> rows = legalDocumentMapper.selectList(
                new LambdaQueryWrapper<SysLegalDocument>()
                        .orderByAsc(SysLegalDocument::getDocType)
                        .orderByDesc(SysLegalDocument::getCreatedAt)
                        .orderByDesc(SysLegalDocument::getId));
        List<LegalDocumentVO> out = new ArrayList<>();
        if (rows != null) {
            for (SysLegalDocument row : rows) {
                out.add(toVO(row, false));
            }
        }
        return out;
    }

    public List<SysLegalDocument> listCurrentDbMajorDocuments() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<SysLegalDocument> rows = legalDocumentMapper.selectList(
                new LambdaQueryWrapper<SysLegalDocument>()
                        .eq(SysLegalDocument::getIsCurrent, 1)
                        .eq(SysLegalDocument::getIsMajor, 1)
                        .orderByAsc(SysLegalDocument::getDocType)
                        .orderByDesc(SysLegalDocument::getId));
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<SysLegalDocument> effective = new ArrayList<>();
        for (SysLegalDocument row : rows) {
            if (row.getEffectiveAt() == null || !row.getEffectiveAt().isAfter(now)) {
                effective.add(row);
            }
        }
        return effective;
    }

    public boolean hasAnyDbDocument() {
        Long cnt = legalDocumentMapper.selectCount(null);
        return cnt != null && cnt > 0;
    }

    @AuditLog(
            module = "COMPLIANCE",
            action = "LEGAL_DOC_PUBLISH",
            resourceType = "LEGAL_DOCUMENT",
            resourceIdSpel = "#result?.id",
            summarySpel = "'发布合规协议 ' + (#req?.docType ?: '') + ' ' + (#req?.version ?: '')")
    @Transactional(rollbackFor = Exception.class)
    public LegalDocumentVO publishDocument(Long adminUserId, LegalDocumentPublishRequest req) {
        if (adminUserId == null) {
            throw new BusinessException(401, "未登录");
        }
        if (req == null) {
            throw new BusinessException(400, "发布参数不能为空");
        }
        String docType = normalizeAndValidateDocType(req.getDocType());
        String version = req.getVersion() == null ? "" : req.getVersion().trim();
        String title = req.getTitle() == null ? "" : req.getTitle().trim();
        String contentMd = req.getContentMd() == null ? "" : req.getContentMd().trim();
        if (version.isEmpty() || title.isEmpty() || contentMd.isEmpty()) {
            throw new BusinessException(400, "版本号、标题与协议正文不能为空");
        }

        Long dupCount = legalDocumentMapper.selectCount(new LambdaQueryWrapper<SysLegalDocument>()
                .eq(SysLegalDocument::getDocType, docType)
                .eq(SysLegalDocument::getVersion, version));
        if (dupCount != null && dupCount > 0) {
            throw new BusinessException(409, "该协议类型的版本号已存在，请使用新的版本号");
        }

        boolean markCurrent = !Boolean.FALSE.equals(req.getIsCurrent());
        boolean markMajor = !Boolean.FALSE.equals(req.getIsMajor());
        if (markCurrent) {
            legalDocumentMapper.update(null, new LambdaUpdateWrapper<SysLegalDocument>()
                    .eq(SysLegalDocument::getDocType, docType)
                    .eq(SysLegalDocument::getIsCurrent, 1)
                    .set(SysLegalDocument::getIsCurrent, 0));
        }

        LocalDateTime now = LocalDateTime.now(clock);
        SysLegalDocument entity = new SysLegalDocument();
        entity.setDocType(docType);
        entity.setVersion(version);
        entity.setTitle(title);
        entity.setContentMd(contentMd);
        entity.setIsMajor(markMajor ? 1 : 0);
        entity.setIsCurrent(markCurrent ? 1 : 0);
        entity.setEffectiveAt(req.getEffectiveAt() != null ? req.getEffectiveAt() : now);
        entity.setCreatedBy(adminUserId);
        entity.setCreatedAt(now);
        legalDocumentMapper.insert(entity);

        return toVO(entity, false);
    }

    public static String normalizeAndValidateDocType(String rawDocType) {
        String normalized = normalizeDocType(rawDocType);
        if (!SUPPORTED_DOC_TYPE_SET.contains(normalized)) {
            throw new BusinessException(400, "不支持的协议类型，仅支持 PRIVACY_POLICY / TERMS_OF_SERVICE / THIRD_PARTY_SHARING");
        }
        return normalized;
    }

    public static String normalizeDocType(String raw) {
        if (raw == null) {
            return "";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if ("PRIVACY".equals(upper)) {
            return DOC_PRIVACY_POLICY;
        }
        if ("TERMS".equals(upper)) {
            return DOC_TERMS_OF_SERVICE;
        }
        return upper;
    }

    public static LegalDocumentVO toVO(SysLegalDocument entity, boolean fallback) {
        return new LegalDocumentVO(
                entity.getId(),
                entity.getDocType(),
                entity.getVersion(),
                entity.getTitle(),
                entity.getContentMd(),
                Integer.valueOf(1).equals(entity.getIsMajor()),
                Integer.valueOf(1).equals(entity.getIsCurrent()),
                fallback,
                entity.getEffectiveAt(),
                entity.getCreatedAt()
        );
    }

    public LegalDocumentVO buildFallbackDocument(String docType) {
        LocalDateTime baselineTime = LocalDateTime.of(2027, 1, 1, 0, 0, 0);
        return switch (docType) {
            case DOC_PRIVACY_POLICY -> new LegalDocumentVO(
                    null,
                    DOC_PRIVACY_POLICY,
                    "v1.0",
                    "驾考直通车隐私政策",
                    """
                    ## 驾考直通车隐私政策（v1.0）

                    本平台严格遵守《中华人民共和国个人信息保护法》（PIPL）及相关法律法规，遵循合法、正当、必要和诚信原则处理您的个人信息。

                    ### 一、我们收集与处理的个人信息
                    1. **账号与身份信息**：用户名、昵称、手机号码、电子邮箱（仅用于登录认证、密码找回与安全通知）。
                    2. **学籍与报名证件信息**：在您主动提交驾校报名、资质入驻或证件识别时收集的姓名、脱敏及 AES-256-GCM 加密存储的身份证件信息、驾培/教练资质编号。
                    3. **学车与考试数据**：模拟考试作答与错题记录、练车预约、签到学时、考场报考及电子培训协议。

                    ### 二、个人信息保护措施
                    - 身份敏感字段采用国密/国际标准 `AES-256-GCM` 密文与 `HMAC-SHA256` 盲索引隔离存储，日志与 AI 提示词严格脱敏。
                    - 私有证件图片、电子协议与个人数据导出包均使用短时签名链路及归属鉴权访问。

                    ### 三、您的个人信息权利
                    1. **查阅与复制权（数据导出）**：您可在工作台「个人资料 → 隐私与数据合规」中导出包含脱敏个人资料、报名、预约、培训、模考与协议同意记录的 ZIP 数据包（下载链接 24 小时有效）。
                    2. **撤回同意与注销权**：您可随时管理协议授权，或通过手机/邮箱二次验证申请注销账号（设 7 天冷静期，冷静期内重登可撤销；到期后系统将不可逆匿名化个人标识，依法留存脱敏财务与审计记录）。
                    """,
                    true,
                    true,
                    true,
                    baselineTime,
                    baselineTime
            );
            case DOC_TERMS_OF_SERVICE -> new LegalDocumentVO(
                    null,
                    DOC_TERMS_OF_SERVICE,
                    "v1.0",
                    "驾考直通车用户服务协议",
                    """
                    ## 驾考直通车用户服务协议（v1.0）

                    欢迎使用「驾考直通车」平台。请您在注册、登录及使用各项功能前仔细阅读本协议。

                    ### 一、服务范围
                    本平台面向学员、教练、驾校及运营管理人员提供驾校口碑查询、科一至科四模拟刷题、AI 智能伴学、练车预约、班型学费支付与电子协议签署等协同服务。

                    ### 二、账号安全与行为规范
                    1. 用户应妥善保管账号、密码与一次性验证码，不得出借或转让账号。
                    2. 严禁利用平台发布涉诈引流、“包过”虚假宣传、人身攻击或批量恶意刷接口行为。
                    3. AI 伴学解析与通过率预测结果基于历史学情计算，仅供参考，不构成官方考试通过承诺。

                    ### 三、班型交易与电子协议
                    - 购买驾校培训班型须确认对应电子培训协议，退费与分账依据平台公示及协议约定执行。
                    - 若加购「不过包赔」考试险，将依据保单条款与实际挂科凭证开展核保与理赔审核。
                    """,
                    true,
                    true,
                    true,
                    baselineTime,
                    baselineTime
            );
            default -> new LegalDocumentVO(
                    null,
                    DOC_THIRD_PARTY_SHARING,
                    "v1.0",
                    "第三方数据共享清单",
                    """
                    ## 第三方数据共享清单（v1.0）

                    为保障驾考核心业务功能实现，我们仅在必要最小化范围内向下列合作方共享经脱敏或加密处理的必要信息：

                    1. **高德地图（AMap）**：用于考场位置地图渲染与地理编码定位；仅传递考场经纬度或地址查询参数，不共享个人身份证件与交易信息。
                    2. **支付宝（Alipay）**：用于学员学费订单、考试险保费支付及原路退款；仅传递商户订单号、交易金额与回调验签参数。
                    3. **短信验证服务商（阿里云 / 腾讯云短信）**：用于发送登录、换绑手机、找回密码、注销验证 OTP 及您主动开启的考前短信提醒；仅传递手机号码与脱敏模板变量。
                    4. **证件 OCR 识别服务商（阿里云 / 百度智能云 OCR）**：仅在您主动点击「智能识别自动填表」时传输待识别证件图片流以提取结构化表单项，需经您人工核对后方可落库。
                    5. **考试险合作网关**：仅在您主动勾选投保或提交理赔凭证时传递投保科目、脱敏学员标识、保单号与挂科理赔凭证，用于保单签发与理赔审核。
                    """,
                    true,
                    true,
                    true,
                    baselineTime,
                    baselineTime
            );
        };
    }
}
