package com.jiakao.ydt.billing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.billing.dto.LedgerSettleRequest;
import com.jiakao.ydt.billing.dto.LedgerSettleResultVO;
import com.jiakao.ydt.billing.dto.SchoolLedgerEntryVO;
import com.jiakao.ydt.billing.dto.SchoolLedgerSummaryVO;
import com.jiakao.ydt.billing.entity.BizSchoolLedger;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.mapper.BizSchoolLedgerMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 校级虚拟分账台账查询、聚合与管理员批量结算确认服务（包 3 §4.4 / AC-S3-10）。
 */
@Service
public class SchoolLedgerService {

    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter NO_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final BizSchoolLedgerMapper ledgerMapper;
    private final BizTuitionOrderMapper orderMapper;
    private final BizTuitionBillMapper billMapper;
    private final SysSchoolMapper schoolMapper;
    private final Clock clock;

    @Autowired
    public SchoolLedgerService(
            BizSchoolLedgerMapper ledgerMapper,
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            SysSchoolMapper schoolMapper) {
        this(ledgerMapper, orderMapper, billMapper, schoolMapper, Clock.system(SHANGHAI_ZONE));
    }

    public SchoolLedgerService(
            BizSchoolLedgerMapper ledgerMapper,
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            SysSchoolMapper schoolMapper,
            Clock clock) {
        this.ledgerMapper = Objects.requireNonNull(ledgerMapper, "ledgerMapper");
        this.orderMapper = Objects.requireNonNull(orderMapper, "orderMapper");
        this.billMapper = Objects.requireNonNull(billMapper, "billMapper");
        this.schoolMapper = schoolMapper;
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    public Page<SchoolLedgerEntryVO> listEntries(
            SecurityUser su,
            Long schoolId,
            String settlementStatus,
            String entryType,
            long current,
            long size) {
        Long scopedSchoolId = resolveReadableSchoolScope(su, schoolId);
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.max(1L, Math.min(100L, size));

        LambdaQueryWrapper<BizSchoolLedger> q = new LambdaQueryWrapper<>();
        if (scopedSchoolId != null) {
            q.eq(BizSchoolLedger::getSchoolId, scopedSchoolId);
        }
        if (settlementStatus != null && !settlementStatus.isBlank() && !"ALL".equalsIgnoreCase(settlementStatus.trim())) {
            q.eq(BizSchoolLedger::getSettlementStatus, settlementStatus.trim().toUpperCase(Locale.ROOT));
        }
        if (entryType != null && !entryType.isBlank() && !"ALL".equalsIgnoreCase(entryType.trim())) {
            q.eq(BizSchoolLedger::getEntryType, entryType.trim().toUpperCase(Locale.ROOT));
        }
        q.orderByDesc(BizSchoolLedger::getCreateTime).orderByDesc(BizSchoolLedger::getId);

        Page<BizSchoolLedger> rawPage = ledgerMapper.selectPage(new Page<>(safeCurrent, safeSize), q);
        List<BizSchoolLedger> records = rawPage == null || rawPage.getRecords() == null
                ? List.of() : rawPage.getRecords();
        Page<SchoolLedgerEntryVO> out = new Page<>(
                rawPage == null ? safeCurrent : rawPage.getCurrent(),
                rawPage == null ? safeSize : rawPage.getSize(),
                rawPage == null ? 0L : rawPage.getTotal());
        out.setRecords(enrichEntries(records));
        return out;
    }

    public SchoolLedgerSummaryVO getSummary(SecurityUser su, Long schoolId) {
        Long scopedSchoolId = resolveReadableSchoolScope(su, schoolId);
        LambdaQueryWrapper<BizSchoolLedger> q = new LambdaQueryWrapper<>();
        if (scopedSchoolId != null) {
            q.eq(BizSchoolLedger::getSchoolId, scopedSchoolId);
        }
        List<BizSchoolLedger> entries = ledgerMapper.selectList(q);
        if (entries == null) {
            entries = List.of();
        }

        BigDecimal totalGrossIncome = BigDecimal.ZERO;
        BigDecimal totalRefundDeduct = BigDecimal.ZERO;
        BigDecimal totalPlatformFee = BigDecimal.ZERO;
        BigDecimal totalSchoolNet = BigDecimal.ZERO;
        BigDecimal pendingSettlementAmount = BigDecimal.ZERO;
        BigDecimal settledAmount = BigDecimal.ZERO;
        long pendingCount = 0L;
        long settledCount = 0L;

        Map<Long, SchoolAccumulator> bySchool = new LinkedHashMap<>();
        for (BizSchoolLedger e : entries) {
            if (e == null) {
                continue;
            }
            BigDecimal gross = safeDecimal(e.getGrossAmount());
            BigDecimal fee = safeDecimal(e.getPlatformFeeAmount());
            BigDecimal net = safeDecimal(e.getSchoolNetAmount());
            SchoolAccumulator acc = bySchool.computeIfAbsent(e.getSchoolId(), id -> new SchoolAccumulator());

            if ("TUITION_INCOME".equals(e.getEntryType())) {
                totalGrossIncome = totalGrossIncome.add(gross);
                acc.totalIncome = acc.totalIncome.add(gross);
            } else if ("REFUND_DEDUCT".equals(e.getEntryType())) {
                totalRefundDeduct = totalRefundDeduct.add(gross.abs());
                acc.totalRefund = acc.totalRefund.add(gross.abs());
            }
            totalPlatformFee = totalPlatformFee.add(fee);
            totalSchoolNet = totalSchoolNet.add(net);
            acc.totalFee = acc.totalFee.add(fee);

            if ("SETTLED".equals(e.getSettlementStatus())) {
                settledAmount = settledAmount.add(net);
                settledCount++;
                acc.settledAmount = acc.settledAmount.add(net);
            } else {
                pendingSettlementAmount = pendingSettlementAmount.add(net);
                pendingCount++;
                acc.pendingAmount = acc.pendingAmount.add(net);
                acc.pendingCount++;
            }
        }

        Map<Long, String> schoolNames = resolveSchoolNames(bySchool.keySet());
        List<SchoolLedgerSummaryVO.SchoolItem> schoolItems = new ArrayList<>();
        for (Map.Entry<Long, SchoolAccumulator> entry : bySchool.entrySet()) {
            Long sid = entry.getKey();
            SchoolAccumulator acc = entry.getValue();
            schoolItems.add(new SchoolLedgerSummaryVO.SchoolItem(
                    sid,
                    schoolNames.get(sid),
                    acc.totalIncome.setScale(2, RoundingMode.HALF_UP),
                    acc.totalRefund.setScale(2, RoundingMode.HALF_UP),
                    acc.totalFee.setScale(2, RoundingMode.HALF_UP),
                    acc.pendingAmount.setScale(2, RoundingMode.HALF_UP),
                    acc.settledAmount.setScale(2, RoundingMode.HALF_UP),
                    acc.pendingCount));
        }

        SchoolLedgerSummaryVO vo = new SchoolLedgerSummaryVO();
        vo.setTotalGrossIncome(totalGrossIncome.setScale(2, RoundingMode.HALF_UP));
        vo.setTotalRefundDeduct(totalRefundDeduct.setScale(2, RoundingMode.HALF_UP));
        vo.setTotalPlatformFee(totalPlatformFee.setScale(2, RoundingMode.HALF_UP));
        vo.setTotalSchoolNet(totalSchoolNet.setScale(2, RoundingMode.HALF_UP));
        vo.setPendingSettlementAmount(pendingSettlementAmount.setScale(2, RoundingMode.HALF_UP));
        vo.setSettledAmount(settledAmount.setScale(2, RoundingMode.HALF_UP));
        vo.setPendingCount(pendingCount);
        vo.setSettledCount(settledCount);
        vo.setSchoolSummaries(schoolItems);
        return vo;
    }

    @AuditLog(
            module = "BILLING",
            action = "LEDGER_SETTLE",
            resourceType = "SCHOOL_LEDGER",
            resourceIdSpel = "#req?.schoolId ?: #result?.schoolId",
            summarySpel = "'管理员结算驾校台账 schoolId=' + (#req?.schoolId ?: #result?.schoolId ?: '')")
    @Transactional(rollbackFor = Exception.class)
    public LedgerSettleResultVO settle(SecurityUser su, LedgerSettleRequest req) {
        if (su == null || !Roles.ADMIN.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅平台管理员可执行校级分账结算确认");
        }
        if (req == null) {
            throw new BusinessException(400, "结算请求参数不能为空");
        }

        List<BizSchoolLedger> entries;
        if (req.getLedgerIds() != null && !req.getLedgerIds().isEmpty()) {
            entries = ledgerMapper.selectByIdsForUpdate(req.getLedgerIds());
        } else {
            if (req.getSchoolId() == null || req.getSchoolId() <= 0) {
                throw new BusinessException(400, "请指定需要结算的驾校编号或勾选台账流水");
            }
            entries = ledgerMapper.selectPendingBySchoolForUpdate(req.getSchoolId());
        }

        if (entries == null || entries.isEmpty()) {
            throw new BusinessException(400, "没有可结算的待结算台账流水");
        }

        Long targetSchoolId = req.getSchoolId() != null && req.getSchoolId() > 0
                ? req.getSchoolId() : entries.get(0).getSchoolId();

        BigDecimal totalGross = BigDecimal.ZERO;
        BigDecimal totalFee = BigDecimal.ZERO;
        BigDecimal totalNet = BigDecimal.ZERO;
        for (BizSchoolLedger e : entries) {
            if (e == null) {
                continue;
            }
            if (!Objects.equals(e.getSchoolId(), targetSchoolId)) {
                throw new BusinessException(400, "单批次结算仅允许同一驾校的台账流水");
            }
            if (!"PENDING_SETTLEMENT".equals(e.getSettlementStatus())) {
                throw new BusinessException(400, "所选流水中包含已结算记录，请重新核对");
            }
            totalGross = totalGross.add(safeDecimal(e.getGrossAmount()));
            totalFee = totalFee.add(safeDecimal(e.getPlatformFeeAmount()));
            totalNet = totalNet.add(safeDecimal(e.getSchoolNetAmount()));
        }

        if (totalNet.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(400, "所选台账待结算净额必须大于 0（当前 ¥" + totalNet.toPlainString() + "），不可执行结算");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        String batchNo = generateBatchNo(now);
        String remark = sanitizeText(req.getSettlementRemark(), 255);

        for (BizSchoolLedger e : entries) {
            if (e == null) {
                continue;
            }
            e.setSettlementStatus("SETTLED");
            e.setSettlementBatchNo(batchNo);
            e.setSettledBy(su.getId());
            e.setSettledAt(now);
            e.setSettlementRemark(remark);
            e.setUpdateTime(now);
            ledgerMapper.updateById(e);
        }

        Map<Long, String> names = resolveSchoolNames(Set.of(targetSchoolId));
        return new LedgerSettleResultVO(
                batchNo,
                targetSchoolId,
                names.get(targetSchoolId),
                entries.size(),
                totalGross.setScale(2, RoundingMode.HALF_UP),
                totalFee.setScale(2, RoundingMode.HALF_UP),
                totalNet.setScale(2, RoundingMode.HALF_UP),
                now);
    }

    private Long resolveReadableSchoolScope(SecurityUser su, Long requestedSchoolId) {
        if (su == null) {
            throw new BusinessException(401, "请先登录");
        }
        String role = su.getRoleCode();
        if (Roles.SCHOOL.equals(role)) {
            if (su.getSchoolId() == null) {
                throw new BusinessException(403, "驾校账号未绑定组织范围");
            }
            if (requestedSchoolId != null && !Objects.equals(requestedSchoolId, su.getSchoolId())) {
                throw new BusinessException(403, "驾校仅可查看本校分账台账");
            }
            return su.getSchoolId();
        }
        if (Roles.ADMIN.equals(role)) {
            return (requestedSchoolId != null && requestedSchoolId > 0) ? requestedSchoolId : null;
        }
        throw new BusinessException(403, "无权查看校级分账台账");
    }

    private List<SchoolLedgerEntryVO> enrichEntries(List<BizSchoolLedger> records) {
        if (records == null || records.isEmpty()) {
            return List.of();
        }
        Set<Long> schoolIds = new LinkedHashSet<>();
        Set<Long> orderIds = new LinkedHashSet<>();
        Set<Long> billIds = new LinkedHashSet<>();
        for (BizSchoolLedger e : records) {
            if (e.getSchoolId() != null) schoolIds.add(e.getSchoolId());
            if (e.getOrderId() != null) orderIds.add(e.getOrderId());
            if (e.getBillId() != null) billIds.add(e.getBillId());
        }
        Map<Long, String> schoolNames = resolveSchoolNames(schoolIds);
        Map<Long, String> orderNos = new HashMap<>();
        if (!orderIds.isEmpty()) {
            List<BizTuitionOrder> orders = orderMapper.selectBatchIds(orderIds);
            if (orders != null) {
                orders.forEach(o -> { if (o != null && o.getId() != null) orderNos.put(o.getId(), o.getOrderNo()); });
            }
        }
        Map<Long, String> billNos = new HashMap<>();
        if (!billIds.isEmpty()) {
            List<BizTuitionBill> bills = billMapper.selectBatchIds(billIds);
            if (bills != null) {
                bills.forEach(b -> { if (b != null && b.getId() != null) billNos.put(b.getId(), b.getBillNo()); });
            }
        }
        return records.stream().map(e -> {
            SchoolLedgerEntryVO vo = SchoolLedgerEntryVO.from(e);
            vo.setSchoolName(schoolNames.get(e.getSchoolId()));
            vo.setOrderNo(orderNos.get(e.getOrderId()));
            vo.setBillNo(billNos.get(e.getBillId()));
            return vo;
        }).toList();
    }

    private Map<Long, String> resolveSchoolNames(Set<Long> schoolIds) {
        Map<Long, String> map = new HashMap<>();
        if (schoolMapper == null || schoolIds == null || schoolIds.isEmpty()) {
            return map;
        }
        List<SysSchool> schools = schoolMapper.selectBatchIds(schoolIds);
        if (schools != null) {
            for (SysSchool s : schools) {
                if (s != null && s.getId() != null) {
                    map.put(s.getId(),
                            s.getShortName() != null && !s.getShortName().isBlank() ? s.getShortName().trim() : s.getName());
                }
            }
        }
        return map;
    }

    private static BigDecimal safeDecimal(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String sanitizeText(String raw, int maxLen) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String generateBatchNo(LocalDateTime now) {
        int rand = ThreadLocalRandom.current().nextInt(100000, 1000000);
        return "STL" + NO_TIME_FMT.format(now) + rand;
    }

    private static final class SchoolAccumulator {
        private BigDecimal totalIncome = BigDecimal.ZERO;
        private BigDecimal totalRefund = BigDecimal.ZERO;
        private BigDecimal totalFee = BigDecimal.ZERO;
        private BigDecimal pendingAmount = BigDecimal.ZERO;
        private BigDecimal settledAmount = BigDecimal.ZERO;
        private long pendingCount = 0L;
    }
}
