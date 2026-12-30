package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.VehicleSaveRequest;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizVehicle;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizVehicleMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 教练车资产台账服务（包 2 §5.3）。
 */
@Service
@RequiredArgsConstructor
public class VehicleService {

    public static final Set<String> TRANSMISSION_TYPES = Set.of("C1", "C2");
    public static final Set<String> VEHICLE_STATUSES = Set.of("AVAILABLE", "MAINTENANCE", "RETIRED");

    private final BizVehicleMapper vehicleMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;

    public List<BizVehicle> listVehicles(
            SecurityUser actor,
            String status,
            String transmissionType,
            String keyword,
            Long requestedSchoolId) {
        LambdaQueryWrapper<BizVehicle> q = new LambdaQueryWrapper<>();
        String role = actor.getRoleCode();
        if (Roles.STUDENT.equals(role)) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, actor.getId()));
            if (st == null || st.getSchoolId() == null) {
                return List.of();
            }
            q.eq(BizVehicle::getSchoolId, st.getSchoolId())
                    .eq(BizVehicle::getStatus, "AVAILABLE");
        } else if (Roles.COACH.equals(role)) {
            SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                    .eq(SysCoach::getUserId, actor.getId()));
            if (coach == null || coach.getSchoolId() == null) {
                return List.of();
            }
            q.eq(BizVehicle::getSchoolId, coach.getSchoolId());
        } else if (Roles.SCHOOL.equals(role)) {
            if (actor.getSchoolId() == null) {
                return List.of();
            }
            q.eq(BizVehicle::getSchoolId, actor.getSchoolId());
        } else if (Roles.ADMIN.equals(role)) {
            if (requestedSchoolId != null) {
                q.eq(BizVehicle::getSchoolId, requestedSchoolId);
            }
        } else {
            throw new BusinessException(403, "无权限查看教练车台账");
        }

        if (!Roles.STUDENT.equals(role) && status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status.trim())) {
            String normalizedStatus = normalizeUpper(status);
            if (!VEHICLE_STATUSES.contains(normalizedStatus)) {
                throw new BusinessException(400, "非法的车辆状态：" + status);
            }
            q.eq(BizVehicle::getStatus, normalizedStatus);
        }
        if (transmissionType != null && !transmissionType.isBlank() && !"ALL".equalsIgnoreCase(transmissionType.trim())) {
            String normalizedTrans = normalizeUpper(transmissionType);
            if (!TRANSMISSION_TYPES.contains(normalizedTrans)) {
                throw new BusinessException(400, "非法的准驾车型：" + transmissionType);
            }
            q.eq(BizVehicle::getTransmissionType, normalizedTrans);
        }
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            q.and(w -> w.like(BizVehicle::getPlateNo, kw).or().like(BizVehicle::getModelName, kw));
        }
        q.orderByAsc(BizVehicle::getId);
        List<BizVehicle> rows = vehicleMapper.selectList(q);
        return rows == null ? List.of() : rows;
    }

    @AuditLog(
            module = "VEHICLE",
            action = "VEHICLE_CREATE",
            resourceType = "VEHICLE",
            summarySpel = "'新增教练车 ' + #req.plateNo")
    @Transactional(rollbackFor = Exception.class)
    public BizVehicle createVehicle(SecurityUser actor, VehicleSaveRequest req) {
        Long schoolId = resolveWritableSchoolId(actor, req != null ? req.getSchoolId() : null);
        String plateNo = normalizePlate(req != null ? req.getPlateNo() : null);
        String transmission = normalizeTransmission(req.getTransmissionType());
        String status = normalizeVehicleStatus(req.getStatus(), "AVAILABLE");

        Long dup = vehicleMapper.selectCount(new LambdaQueryWrapper<BizVehicle>()
                .eq(BizVehicle::getSchoolId, schoolId)
                .eq(BizVehicle::getPlateNo, plateNo));
        if (dup != null && dup > 0) {
            throw new BusinessException(400, "本校已存在相同车牌号「" + plateNo + "」的教练车");
        }
        validateCoachBelongsToSchool(req.getCoachId(), schoolId);

        BizVehicle v = new BizVehicle();
        v.setSchoolId(schoolId);
        v.setPlateNo(plateNo);
        v.setModelName(trimToNull(req.getModelName(), 64));
        v.setTransmissionType(transmission);
        v.setCoachId(req.getCoachId());
        v.setStatus(status);
        v.setInspectionExpireDate(req.getInspectionExpireDate());
        v.setInsuranceExpireDate(req.getInsuranceExpireDate());
        v.setRemark(trimToNull(req.getRemark(), 255));
        vehicleMapper.insert(v);
        return v;
    }

    @AuditLog(
            module = "VEHICLE",
            action = "VEHICLE_UPDATE",
            resourceType = "VEHICLE",
            resourceIdSpel = "#id",
            summarySpel = "'更新教练车 id=' + #id")
    @Transactional(rollbackFor = Exception.class)
    public BizVehicle updateVehicle(SecurityUser actor, Long id, VehicleSaveRequest req) {
        BizVehicle existing = requireWritableVehicle(actor, id);
        String plateNo = normalizePlate(req != null ? req.getPlateNo() : null);
        String transmission = normalizeTransmission(req.getTransmissionType());
        String status = normalizeVehicleStatus(req.getStatus(), existing.getStatus());

        Long dup = vehicleMapper.selectCount(new LambdaQueryWrapper<BizVehicle>()
                .eq(BizVehicle::getSchoolId, existing.getSchoolId())
                .eq(BizVehicle::getPlateNo, plateNo)
                .ne(BizVehicle::getId, id));
        if (dup != null && dup > 0) {
            throw new BusinessException(400, "本校已存在相同车牌号「" + plateNo + "」的教练车");
        }
        validateCoachBelongsToSchool(req.getCoachId(), existing.getSchoolId());

        String modelName = trimToNull(req.getModelName(), 64);
        String remark = trimToNull(req.getRemark(), 255);

        vehicleMapper.update(null, new LambdaUpdateWrapper<BizVehicle>()
                .eq(BizVehicle::getId, id)
                .set(BizVehicle::getPlateNo, plateNo)
                .set(BizVehicle::getModelName, modelName)
                .set(BizVehicle::getTransmissionType, transmission)
                .set(BizVehicle::getCoachId, req.getCoachId())
                .set(BizVehicle::getStatus, status)
                .set(BizVehicle::getInspectionExpireDate, req.getInspectionExpireDate())
                .set(BizVehicle::getInsuranceExpireDate, req.getInsuranceExpireDate())
                .set(BizVehicle::getRemark, remark));

        existing.setPlateNo(plateNo);
        existing.setModelName(modelName);
        existing.setTransmissionType(transmission);
        existing.setCoachId(req.getCoachId());
        existing.setStatus(status);
        existing.setInspectionExpireDate(req.getInspectionExpireDate());
        existing.setInsuranceExpireDate(req.getInsuranceExpireDate());
        existing.setRemark(remark);
        return existing;
    }

    @AuditLog(
            module = "VEHICLE",
            action = "VEHICLE_STATUS_CHANGE",
            resourceType = "VEHICLE",
            resourceIdSpel = "#id",
            summarySpel = "'变更教练车状态 id=' + #id + ' -> ' + #status")
    @Transactional(rollbackFor = Exception.class)
    public BizVehicle updateStatus(SecurityUser actor, Long id, String status) {
        BizVehicle existing = requireWritableVehicle(actor, id);
        String normalized = normalizeVehicleStatus(status, null);
        existing.setStatus(normalized);
        vehicleMapper.updateById(existing);
        return existing;
    }

    @AuditLog(
            module = "VEHICLE",
            action = "VEHICLE_DELETE",
            resourceType = "VEHICLE",
            resourceIdSpel = "#id",
            summarySpel = "'删除教练车 id=' + #id")
    @Transactional(rollbackFor = Exception.class)
    public void deleteVehicle(SecurityUser actor, Long id) {
        requireWritableVehicle(actor, id);
        Long activeAppts = appointmentMapper.selectCount(new LambdaQueryWrapper<BizAppointment>()
                .eq(BizAppointment::getVehicleId, id)
                .in(BizAppointment::getStatus, List.of("BOOKED", "CHECKED_IN")));
        if (activeAppts != null && activeAppts > 0) {
            throw new BusinessException(400, "该教练车存在 " + activeAppts + " 条未完成的练车预约，暂不支持删除，请先调整为维修或退役状态");
        }
        vehicleMapper.deleteById(id);
    }

    /**
     * 预约时校验显式指定车辆，或未指定时自动尝试匹配教练绑定的默认可用且无冲突教练车（无空闲车时返回 null 不阻塞预约）。
     */
    public Long resolveAndValidateVehicleForBooking(
            Long schoolId,
            Long coachId,
            Long requestedVehicleId,
            LocalDateTime start,
            LocalDateTime end) {
        if (requestedVehicleId != null) {
            BizVehicle v = vehicleMapper.selectById(requestedVehicleId);
            if (v == null || !Objects.equals(schoolId, v.getSchoolId())) {
                throw new BusinessException(400, "所选教练车不存在或不属于本驾校");
            }
            if (!"AVAILABLE".equalsIgnoreCase(v.getStatus())) {
                throw new BusinessException(400, "所选教练车当前不可用（维修中或已退役）");
            }
            return v.getId();
        }
        List<BizVehicle> defaults = vehicleMapper.selectList(new LambdaQueryWrapper<BizVehicle>()
                .eq(BizVehicle::getSchoolId, schoolId)
                .eq(BizVehicle::getCoachId, coachId)
                .eq(BizVehicle::getStatus, "AVAILABLE")
                .orderByAsc(BizVehicle::getId));
        if (defaults == null || defaults.isEmpty()) {
            return null;
        }
        for (BizVehicle candidate : defaults) {
            if (candidate == null || candidate.getId() == null) {
                continue;
            }
            List<BizAppointment> vehicleConflicts = appointmentMapper.selectList(
                    new LambdaQueryWrapper<BizAppointment>()
                            .eq(BizAppointment::getVehicleId, candidate.getId())
                            .in(BizAppointment::getStatus, List.of("BOOKED", "CHECKED_IN"))
                            .lt(BizAppointment::getAppointmentTime, end)
                            .apply("COALESCE(appointment_end_time, DATE_ADD(appointment_time, INTERVAL COALESCE(duration_minutes, 120) MINUTE)) > {0}", start));
            if (vehicleConflicts == null || vehicleConflicts.isEmpty()) {
                return candidate.getId();
            }
        }
        return null;
    }

    private Long resolveWritableSchoolId(SecurityUser actor, Long requestedSchoolId) {
        if (Roles.SCHOOL.equals(actor.getRoleCode())) {
            if (actor.getSchoolId() == null) {
                throw new BusinessException(403, "当前驾校账号未绑定驾校");
            }
            if (requestedSchoolId != null && !Objects.equals(requestedSchoolId, actor.getSchoolId())) {
                throw new BusinessException(403, "无权操作其他驾校车辆");
            }
            return actor.getSchoolId();
        }
        if (Roles.ADMIN.equals(actor.getRoleCode())) {
            if (requestedSchoolId == null) {
                throw new BusinessException(400, "管理员新增教练车时必须指定 schoolId");
            }
            return requestedSchoolId;
        }
        throw new BusinessException(403, "仅驾校与管理员可管理教练车台账");
    }

    private BizVehicle requireWritableVehicle(SecurityUser actor, Long id) {
        if (id == null) {
            throw new BusinessException(400, "车辆编号不能为空");
        }
        if (!Roles.SCHOOL.equals(actor.getRoleCode()) && !Roles.ADMIN.equals(actor.getRoleCode())) {
            throw new BusinessException(403, "仅驾校与管理员可管理教练车台账");
        }
        BizVehicle existing = vehicleMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(404, "教练车不存在");
        }
        if (Roles.SCHOOL.equals(actor.getRoleCode())
                && (actor.getSchoolId() == null || !actor.getSchoolId().equals(existing.getSchoolId()))) {
            throw new BusinessException(403, "无权操作其他驾校的教练车");
        }
        return existing;
    }

    private void validateCoachBelongsToSchool(Long coachId, Long schoolId) {
        if (coachId == null) {
            return;
        }
        SysCoach coach = coachMapper.selectById(coachId);
        if (coach == null || !Objects.equals(schoolId, coach.getSchoolId())) {
            throw new BusinessException(400, "默认绑定教练不存在或不属于本驾校");
        }
    }

    private static String normalizePlate(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "车牌号不能为空");
        }
        String cleaned = raw.trim().toUpperCase(Locale.ROOT);
        if (cleaned.length() > 24) {
            throw new BusinessException(400, "车牌号长度不能超过 24 位");
        }
        return cleaned;
    }

    private static String normalizeTransmission(String raw) {
        String normalized = normalizeUpper(raw);
        if (!TRANSMISSION_TYPES.contains(normalized)) {
            throw new BusinessException(400, "准驾车型仅支持 C1 或 C2");
        }
        return normalized;
    }

    private static String normalizeVehicleStatus(String raw, String defaultVal) {
        if (raw == null || raw.isBlank()) {
            if (defaultVal != null) {
                return defaultVal;
            }
            throw new BusinessException(400, "车辆状态不能为空");
        }
        String normalized = normalizeUpper(raw);
        if (!VEHICLE_STATUSES.contains(normalized)) {
            throw new BusinessException(400, "车辆状态仅支持 AVAILABLE、MAINTENANCE 或 RETIRED");
        }
        return normalized;
    }

    private static String normalizeUpper(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    private static String trimToNull(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }
}
