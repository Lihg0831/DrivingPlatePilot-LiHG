package com.jiakao.ydt.security.crypto;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.audit.AuditLog;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 管理员存量明文身份证幂等加密回填服务（§5.1 / AC-S1-08，单次最多处理 500 行）。
 */
@Service
@RequiredArgsConstructor
public class PiiBackfillService {

    public static final int MAX_BATCH_SIZE = 500;

    private final SysStudentMapper studentMapper;
    private final BizEnrollmentMapper enrollmentMapper;
    private final PiiCryptoService piiCryptoService;

    @AuditLog(
            module = "USER",
            action = "PII_BACKFILL",
            resourceType = "PII_ID_CARD",
            summarySpel = "'执行存量身份证密文回填 limit=' + #limit")
    @Transactional(rollbackFor = Exception.class)
    public PiiBackfillResultVO backfillBatch(int limit) {
        if (!piiCryptoService.isMasterKeyConfigured()) {
            throw new BusinessException(400, "未配置 PII 主密钥（APP_PII_MASTER_KEY / AI_AGENT_CONFIG_MASTER_KEY），无法执行存量身份证密文回填");
        }
        int safeLimit = Math.max(1, Math.min(MAX_BATCH_SIZE, limit));

        List<SysStudent> studentCandidates = safeList(studentMapper.selectList(
                new LambdaQueryWrapper<SysStudent>()
                        .isNull(SysStudent::getIdCardCipher)
                        .isNotNull(SysStudent::getIdCardNo)
                        .ne(SysStudent::getIdCardNo, "")
                        .notLike(SysStudent::getIdCardNo, "*")
                        .orderByAsc(SysStudent::getId)
                        .last("LIMIT " + safeLimit)));

        int studentsScanned = studentCandidates.size();
        int studentsMigrated = 0;
        for (SysStudent st : studentCandidates) {
            if (st == null || st.getIdCardCipher() != null) {
                continue;
            }
            String raw = st.getIdCardNo();
            if (raw == null || raw.isBlank() || PiiCryptoService.looksLikeMasked(raw)) {
                continue;
            }
            PiiCryptoService.ProtectedIdCard p = piiCryptoService.protectIdCard(raw, PiiCryptoService.AAD_STUDENT);
            if (p.cipher() == null) {
                continue;
            }
            st.setIdCardCipher(p.cipher());
            st.setIdCardHash(p.hash());
            st.setIdCardMasked(p.masked());
            st.setIdCardNo(p.masked());
            studentMapper.updateById(st);
            studentsMigrated++;
        }

        int remaining = Math.max(0, safeLimit - studentsScanned);
        int enrollmentsScanned = 0;
        int enrollmentsMigrated = 0;
        if (remaining > 0) {
            List<BizEnrollment> enrollmentCandidates = safeList(enrollmentMapper.selectList(
                    new LambdaQueryWrapper<BizEnrollment>()
                            .isNull(BizEnrollment::getIdCardCipher)
                            .isNotNull(BizEnrollment::getIdCard)
                            .ne(BizEnrollment::getIdCard, "")
                            .notLike(BizEnrollment::getIdCard, "*")
                            .orderByAsc(BizEnrollment::getId)
                            .last("LIMIT " + remaining)));
            enrollmentsScanned = enrollmentCandidates.size();
            for (BizEnrollment e : enrollmentCandidates) {
                if (e == null || e.getIdCardCipher() != null) {
                    continue;
                }
                String raw = e.getIdCard();
                if (raw == null || raw.isBlank() || PiiCryptoService.looksLikeMasked(raw)) {
                    continue;
                }
                PiiCryptoService.ProtectedIdCard p = piiCryptoService.protectIdCard(raw, PiiCryptoService.AAD_ENROLLMENT);
                if (p.cipher() == null) {
                    continue;
                }
                e.setIdCardCipher(p.cipher());
                e.setIdCardHash(p.hash());
                e.setIdCardMasked(p.masked());
                e.setIdCard(p.masked());
                enrollmentMapper.updateById(e);
                enrollmentsMigrated++;
            }
        }

        int totalMigrated = studentsMigrated + enrollmentsMigrated;
        boolean hasMore = (studentsScanned + enrollmentsScanned) >= safeLimit;
        return new PiiBackfillResultVO(
                studentsScanned,
                studentsMigrated,
                enrollmentsScanned,
                enrollmentsMigrated,
                totalMigrated,
                hasMore);
    }

    private static <T> List<T> safeList(List<T> rows) {
        return rows == null ? List.of() : rows;
    }

    public record PiiBackfillResultVO(
            int studentsScanned,
            int studentsMigrated,
            int enrollmentsScanned,
            int enrollmentsMigrated,
            int totalMigrated,
            boolean hasMore) {
    }
}
