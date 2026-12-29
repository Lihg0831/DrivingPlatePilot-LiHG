package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.CreateInviteCodeRequest;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysSchoolInviteCode;
import com.jiakao.ydt.mapper.SysSchoolInviteCodeMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 驾校教练邀请码管理与原子消费服务（§3.1–3.2 / AC-S1-03）。
 */
@Service
@RequiredArgsConstructor
public class SchoolInviteCodeService {

    /** 去除 0/O/1/I 的 32 位无歧义大写字母与数字表 */
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 8;
    private static final int DEFAULT_MAX_USES = 20;
    private static final int MAX_USES_LIMIT = 500;

    private final SysSchoolInviteCodeMapper inviteCodeMapper;
    private final SysSchoolMapper schoolMapper;
    private final SecureRandom secureRandom = new SecureRandom();

    public List<SysSchoolInviteCode> listCodes(SecurityUser su, Long requestedSchoolId) {
        requireAdminOrSchool(su);
        Long targetSchoolId;
        if (Roles.SCHOOL.equals(su.getRoleCode())) {
            if (su.getSchoolId() == null) {
                throw new BusinessException(403, "当前驾校账号未绑定驾校");
            }
            if (requestedSchoolId != null && !Objects.equals(requestedSchoolId, su.getSchoolId())) {
                throw new BusinessException(403, "无权查看其他驾校的邀请码");
            }
            targetSchoolId = su.getSchoolId();
        } else {
            targetSchoolId = requestedSchoolId;
        }
        LambdaQueryWrapper<SysSchoolInviteCode> query = new LambdaQueryWrapper<>();
        if (targetSchoolId != null) {
            query.eq(SysSchoolInviteCode::getSchoolId, targetSchoolId);
        }
        query.orderByDesc(SysSchoolInviteCode::getId);
        return inviteCodeMapper.selectList(query);
    }

    @AuditLog(
            module = "SCHOOL",
            action = "INVITE_CODE_CREATE",
            resourceType = "INVITE_CODE",
            resourceIdSpel = "#result?.code",
            summarySpel = "'创建驾校教练邀请码: schoolId=' + (#result?.schoolId ?: '') + ', maxUses=' + (#result?.maxUses ?: '')")
    @Transactional(rollbackFor = Exception.class)
    public SysSchoolInviteCode createCode(SecurityUser su, CreateInviteCodeRequest req) {
        requireAdminOrSchool(su);
        Long schoolId;
        if (Roles.SCHOOL.equals(su.getRoleCode())) {
            if (su.getSchoolId() == null) {
                throw new BusinessException(403, "当前驾校账号未绑定驾校");
            }
            if (req != null && req.getSchoolId() != null && !Objects.equals(req.getSchoolId(), su.getSchoolId())) {
                throw new BusinessException(403, "无权为其他驾校生成邀请码");
            }
            schoolId = su.getSchoolId();
        } else {
            schoolId = req == null ? null : req.getSchoolId();
            if (schoolId == null) {
                throw new BusinessException(400, "请选择所属驾校");
            }
        }

        SysSchool school = schoolMapper.selectById(schoolId);
        if (school == null || !Objects.equals(school.getStatus(), 1)) {
            throw new BusinessException(400, "驾校不存在或尚未通过审核启用");
        }

        int maxUses = (req == null || req.getMaxUses() == null) ? DEFAULT_MAX_USES : req.getMaxUses();
        if (maxUses < 1 || maxUses > MAX_USES_LIMIT) {
            throw new BusinessException(400, "最大可用次数需在 1 到 " + MAX_USES_LIMIT + " 之间");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = null;
        if (req != null && req.getExpiresAt() != null) {
            if (!req.getExpiresAt().isAfter(now)) {
                throw new BusinessException(400, "邀请码过期时间必须晚于当前时间");
            }
            expiresAt = req.getExpiresAt();
        } else if (req != null && req.getExpireDays() != null) {
            if (req.getExpireDays() < 1 || req.getExpireDays() > 365) {
                throw new BusinessException(400, "邀请码有效天数需在 1 到 365 天之间");
            }
            expiresAt = now.plusDays(req.getExpireDays());
        }

        String code = generateUniqueCode();
        SysSchoolInviteCode row = new SysSchoolInviteCode();
        row.setSchoolId(schoolId);
        row.setCode(code);
        row.setMaxUses(maxUses);
        row.setUsedCount(0);
        row.setExpiresAt(expiresAt);
        row.setStatus(1);
        row.setCreatedBy(su.getId());
        row.setCreateTime(now);
        inviteCodeMapper.insert(row);
        return row;
    }

    @AuditLog(
            module = "SCHOOL",
            action = "INVITE_CODE_REVOKE",
            resourceType = "INVITE_CODE",
            resourceIdSpel = "#id",
            summary = "作废驾校教练邀请码")
    @Transactional(rollbackFor = Exception.class)
    public SysSchoolInviteCode revokeCode(SecurityUser su, Long id) {
        requireAdminOrSchool(su);
        SysSchoolInviteCode row = inviteCodeMapper.selectById(id);
        if (row == null) {
            throw new BusinessException(404, "邀请码不存在");
        }
        if (Roles.SCHOOL.equals(su.getRoleCode()) && !Objects.equals(row.getSchoolId(), su.getSchoolId())) {
            throw new BusinessException(403, "无权作废其他驾校的邀请码");
        }
        if (!Objects.equals(row.getStatus(), 0)) {
            row.setStatus(0);
            inviteCodeMapper.updateById(row);
        }
        return row;
    }

    /**
     * 在外层注册事务内以行锁 + 条件自增原子消费邀请码，严防高并发超发（Review Focus #4）。
     */
    @Transactional(rollbackFor = Exception.class)
    public String consumeValidCode(Long schoolId, String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            throw new BusinessException(400, "邀请码不能为空");
        }
        String normalized = rawCode.trim().toUpperCase(Locale.ROOT);
        SysSchoolInviteCode row = inviteCodeMapper.selectByCodeForUpdate(normalized);
        if (row == null) {
            throw new BusinessException(400, "驾校邀请码无效，请核对后重试");
        }
        if (!Objects.equals(row.getSchoolId(), schoolId)) {
            throw new BusinessException(400, "该邀请码不属于所选驾校");
        }
        if (!Objects.equals(row.getStatus(), 1)) {
            throw new BusinessException(400, "该邀请码已作废");
        }
        LocalDateTime now = LocalDateTime.now();
        if (row.getExpiresAt() != null && !row.getExpiresAt().isAfter(now)) {
            throw new BusinessException(400, "该邀请码已过期");
        }
        int used = row.getUsedCount() == null ? 0 : row.getUsedCount();
        int max = row.getMaxUses() == null ? 0 : row.getMaxUses();
        if (used >= max) {
            throw new BusinessException(400, "该邀请码已达到最大使用次数");
        }
        int updated = inviteCodeMapper.incrementUsedCountIfAvailable(row.getId(), now);
        if (updated <= 0) {
            throw new BusinessException(400, "该邀请码已失效或已达到最大使用次数");
        }
        return normalized;
    }

    private String generateUniqueCode() {
        for (int attempt = 0; attempt < 8; attempt++) {
            StringBuilder sb = new StringBuilder(CODE_LENGTH);
            for (int i = 0; i < CODE_LENGTH; i++) {
                sb.append(CODE_ALPHABET.charAt(secureRandom.nextInt(CODE_ALPHABET.length())));
            }
            String candidate = sb.toString();
            Long exists = inviteCodeMapper.selectCount(new LambdaQueryWrapper<SysSchoolInviteCode>()
                    .eq(SysSchoolInviteCode::getCode, candidate));
            if (exists == null || exists == 0L) {
                return candidate;
            }
        }
        throw new BusinessException(500, "生成邀请码冲突，请重试");
    }

    private static void requireAdminOrSchool(SecurityUser su) {
        if (su == null || (!Roles.ADMIN.equals(su.getRoleCode()) && !Roles.SCHOOL.equals(su.getRoleCode()))) {
            throw new BusinessException(403, "仅平台管理员或驾校管理员可执行该操作");
        }
    }
}
