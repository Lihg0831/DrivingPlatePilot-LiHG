package com.jiakao.ydt.compliance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.compliance.config.ComplianceProperties;
import com.jiakao.ydt.compliance.dto.ConsentLogVO;
import com.jiakao.ydt.compliance.dto.DataExportTaskVO;
import com.jiakao.ydt.compliance.entity.BizDataExportTask;
import com.jiakao.ydt.compliance.mapper.BizDataExportTaskMapper;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.service.AuthService;
import com.jiakao.ydt.storage.MediaStorageService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * PIPL 合规中心 — 个人数据脱敏可携带导出服务（FEAT-04 / CR-4）。
 * <p>严格剥离密码哈希、身份证密文/盲索引、token_version、风控内部标识及系统密钥，
 * 仅通过后端内部 {@link MediaStorageService#storeComplianceExport} 写入私有存储并签发 24h 下载链接。</p>
 */
@Service
public class DataExportService {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_READY = "READY";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_EXPIRED = "EXPIRED";

    private static final DateTimeFormatter FILE_TS_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final BizDataExportTaskMapper exportTaskMapper;
    private final SysUserMapper userMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final SysSchoolMapper schoolMapper;
    private final BizEnrollmentMapper enrollmentMapper;
    private final BizTuitionOrderMapper tuitionOrderMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final BizTrainingMapper trainingMapper;
    private final BizMockExamMapper mockExamMapper;
    private final ConsentService consentService;
    private final MediaStorageService mediaStorageService;
    private final ComplianceProperties complianceProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public DataExportService(
            BizDataExportTaskMapper exportTaskMapper,
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            BizEnrollmentMapper enrollmentMapper,
            ObjectProvider<BizTuitionOrderMapper> tuitionOrderMapperProvider,
            BizAppointmentMapper appointmentMapper,
            BizTrainingMapper trainingMapper,
            BizMockExamMapper mockExamMapper,
            ConsentService consentService,
            MediaStorageService mediaStorageService,
            ComplianceProperties complianceProperties,
            ObjectMapper objectMapper) {
        this(
                exportTaskMapper, userMapper, studentMapper, coachMapper, schoolMapper,
                enrollmentMapper,
                tuitionOrderMapperProvider == null ? null : tuitionOrderMapperProvider.getIfAvailable(),
                appointmentMapper, trainingMapper, mockExamMapper,
                consentService, mediaStorageService, complianceProperties, objectMapper,
                Clock.system(LegalDocumentService.SHANGHAI_ZONE));
    }

    public DataExportService(
            BizDataExportTaskMapper exportTaskMapper,
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            BizEnrollmentMapper enrollmentMapper,
            @Nullable BizTuitionOrderMapper tuitionOrderMapper,
            BizAppointmentMapper appointmentMapper,
            BizTrainingMapper trainingMapper,
            BizMockExamMapper mockExamMapper,
            ConsentService consentService,
            MediaStorageService mediaStorageService,
            ComplianceProperties complianceProperties,
            ObjectMapper objectMapper,
            Clock clock) {
        this.exportTaskMapper = Objects.requireNonNull(exportTaskMapper, "exportTaskMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.enrollmentMapper = Objects.requireNonNull(enrollmentMapper, "enrollmentMapper");
        this.tuitionOrderMapper = tuitionOrderMapper;
        this.appointmentMapper = Objects.requireNonNull(appointmentMapper, "appointmentMapper");
        this.trainingMapper = Objects.requireNonNull(trainingMapper, "trainingMapper");
        this.mockExamMapper = Objects.requireNonNull(mockExamMapper, "mockExamMapper");
        this.consentService = Objects.requireNonNull(consentService, "consentService");
        this.mediaStorageService = Objects.requireNonNull(mediaStorageService, "mediaStorageService");
        this.complianceProperties = complianceProperties == null ? new ComplianceProperties() : complianceProperties;
        this.objectMapper = (objectMapper == null ? new ObjectMapper() : objectMapper.copy())
                .enable(SerializationFeature.INDENT_OUTPUT);
        this.clock = clock == null ? Clock.system(LegalDocumentService.SHANGHAI_ZONE) : clock;
    }

    @AuditLog(
            module = "COMPLIANCE",
            action = "DATA_EXPORT_CREATE",
            resourceType = "DATA_EXPORT_TASK",
            resourceIdSpel = "#result?.id",
            summary = "生成个人脱敏数据可携带 ZIP 导出包")
    public DataExportTaskVO exportMyData(Long userId) {
        if (userId == null) {
            throw new BusinessException(401, "未登录");
        }
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(404, "用户不存在");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        BizDataExportTask task = new BizDataExportTask();
        task.setUserId(userId);
        task.setStatus(STATUS_PENDING);
        task.setCreatedAt(now);
        exportTaskMapper.insert(task);

        try {
            SysStudent student = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getUserId, userId));
            SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                    .eq(SysCoach::getUserId, userId));
            SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                    .eq(SysSchool::getUserId, userId));

            Map<String, Object> profileJson = buildMaskedProfile(user, student, coach, school, now);
            List<Map<String, Object>> enrollmentsJson = buildMaskedEnrollments(user, student);
            List<Map<String, Object>> appointmentsJson = buildAppointments(student, coach);
            List<Map<String, Object>> trainingsJson = buildTrainings(student, coach);
            List<Map<String, Object>> mockExamsJson = buildMockExams(userId);
            List<ConsentLogVO> consentsJson = consentService.listUserConsents(userId);

            byte[] zipBytes = buildZipPackage(
                    profileJson,
                    enrollmentsJson,
                    appointmentsJson,
                    trainingsJson,
                    mockExamsJson,
                    consentsJson
            );

            long ttlSeconds = Math.max(300L, complianceProperties.getExportTtlSeconds());
            String filename = "ydt-personal-data-" + FILE_TS_FMT.format(now) + ".zip";
            SysMediaFile mediaFile = mediaStorageService.storeComplianceExport(userId, zipBytes, filename, ttlSeconds);

            LocalDateTime completedAt = LocalDateTime.now(clock);
            LocalDateTime expiresAt = mediaFile.getExpiresAt() != null
                    ? mediaFile.getExpiresAt()
                    : completedAt.plusSeconds(ttlSeconds);

            task.setStatus(STATUS_READY);
            task.setMediaFileId(mediaFile.getId());
            task.setExpiresAt(expiresAt);
            task.setCompletedAt(completedAt);
            exportTaskMapper.updateById(task);

            String downloadUrl = mediaStorageService.buildSignedComplianceExportUrl(mediaFile.getId(), ttlSeconds);
            return new DataExportTaskVO(
                    task.getId(),
                    task.getStatus(),
                    task.getMediaFileId(),
                    downloadUrl,
                    task.getExpiresAt(),
                    null,
                    task.getCreatedAt(),
                    task.getCompletedAt()
            );
        } catch (RuntimeException ex) {
            task.setStatus(STATUS_FAILED);
            task.setErrorMessage(truncate(ex.getMessage(), 255));
            task.setCompletedAt(LocalDateTime.now(clock));
            exportTaskMapper.updateById(task);
            throw ex;
        }
    }

    public DataExportTaskVO getLatestExport(Long userId) {
        if (userId == null) {
            throw new BusinessException(401, "未登录");
        }
        BizDataExportTask latest = exportTaskMapper.selectOne(
                new LambdaQueryWrapper<BizDataExportTask>()
                        .eq(BizDataExportTask::getUserId, userId)
                        .orderByDesc(BizDataExportTask::getCreatedAt)
                        .orderByDesc(BizDataExportTask::getId)
                        .last("LIMIT 1"));
        if (latest == null) {
            return null;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        String status = latest.getStatus();
        String downloadUrl = null;
        if (STATUS_READY.equals(status)) {
            if (latest.getExpiresAt() != null && !latest.getExpiresAt().isAfter(now)) {
                status = STATUS_EXPIRED;
                latest.setStatus(STATUS_EXPIRED);
                exportTaskMapper.updateById(latest);
            } else if (latest.getMediaFileId() != null) {
                long remaining = latest.getExpiresAt() != null
                        ? Math.max(60L, java.time.Duration.between(now, latest.getExpiresAt()).getSeconds())
                        : Math.max(300L, complianceProperties.getExportTtlSeconds());
                downloadUrl = mediaStorageService.buildSignedComplianceExportUrl(latest.getMediaFileId(), remaining);
            }
        }
        return new DataExportTaskVO(
                latest.getId(),
                status,
                latest.getMediaFileId(),
                downloadUrl,
                latest.getExpiresAt(),
                latest.getErrorMessage(),
                latest.getCreatedAt(),
                latest.getCompletedAt()
        );
    }

    private Map<String, Object> buildMaskedProfile(
            SysUser user,
            @Nullable SysStudent student,
            @Nullable SysCoach coach,
            @Nullable SysSchool school,
            LocalDateTime exportedAt) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("exportedAt", exportedAt);

        Map<String, Object> uMap = new LinkedHashMap<>();
        uMap.put("id", user.getId());
        uMap.put("username", user.getUsername());
        uMap.put("nickname", user.getNickname());
        uMap.put("roleCode", user.getRoleCode());
        uMap.put("schoolId", user.getSchoolId());
        uMap.put("phoneMasked", user.getPhone() == null || user.getPhone().isBlank()
                ? null : DevLogVerificationChannel.maskPhone(user.getPhone()));
        uMap.put("emailMasked", user.getEmail() == null || user.getEmail().isBlank()
                ? null : DevLogVerificationChannel.maskEmail(user.getEmail()));
        uMap.put("createTime", user.getCreateTime());
        root.put("account", uMap);

        if (student != null) {
            Map<String, Object> stMap = new LinkedHashMap<>();
            stMap.put("studentId", student.getId());
            stMap.put("schoolId", student.getSchoolId());
            stMap.put("coachId", student.getCoachId());
            String maskedId = student.getIdCardMasked() != null && !student.getIdCardMasked().isBlank()
                    ? student.getIdCardMasked()
                    : AuthService.maskIdCard(student.getIdCardNo());
            stMap.put("idCardMasked", maskedId);
            stMap.put("enrollDate", student.getEnrollDate());
            stMap.put("learningStage", student.getLearningStage());
            stMap.put("learningPermitIssueDate", student.getLearningPermitIssueDate());
            stMap.put("learningPermitExpireDate", student.getLearningPermitExpireDate());
            stMap.put("withdrawStatus", student.getWithdrawStatus());
            stMap.put("withdrawnAt", student.getWithdrawnAt());
            root.put("studentProfile", stMap);
        }

        if (coach != null) {
            Map<String, Object> cMap = new LinkedHashMap<>();
            cMap.put("coachId", coach.getId());
            cMap.put("schoolId", coach.getSchoolId());
            cMap.put("licenseNo", coach.getLicenseNo());
            cMap.put("specialty", coach.getSpecialty());
            cMap.put("intro", coach.getIntro());
            cMap.put("auditStatus", coach.getAuditStatus());
            root.put("coachProfile", cMap);
        }

        if (school != null) {
            Map<String, Object> sMap = new LinkedHashMap<>();
            sMap.put("schoolId", school.getId());
            sMap.put("name", school.getName());
            sMap.put("shortName", school.getShortName());
            sMap.put("city", school.getCity());
            sMap.put("licenseNo", school.getLicenseNo());
            sMap.put("address", school.getAddress());
            sMap.put("contactName", school.getContactName());
            sMap.put("contactPhoneMasked", school.getContactPhone() == null || school.getContactPhone().isBlank()
                    ? null : DevLogVerificationChannel.maskPhone(school.getContactPhone()));
            sMap.put("contactEmailMasked", school.getContactEmail() == null || school.getContactEmail().isBlank()
                    ? null : DevLogVerificationChannel.maskEmail(school.getContactEmail()));
            sMap.put("auditStatus", school.getAuditStatus());
            root.put("schoolProfile", sMap);
        }
        return root;
    }

    private List<Map<String, Object>> buildMaskedEnrollments(SysUser user, @Nullable SysStudent student) {
        Map<Long, BizEnrollment> matched = new LinkedHashMap<>();
        if (tuitionOrderMapper != null) {
            List<BizTuitionOrder> orders = tuitionOrderMapper.selectList(
                    new LambdaQueryWrapper<BizTuitionOrder>()
                            .eq(BizTuitionOrder::getStudentUserId, user.getId()));
            Set<Long> orderIds = new LinkedHashSet<>();
            if (orders != null) {
                for (BizTuitionOrder o : orders) {
                    if (o != null && o.getEnrollmentId() != null) {
                        BizEnrollment en = enrollmentMapper.selectById(o.getEnrollmentId());
                        if (en != null) {
                            matched.put(en.getId(), en);
                        }
                    }
                    if (o != null && o.getId() != null) {
                        orderIds.add(o.getId());
                    }
                }
            }
            if (!orderIds.isEmpty()) {
                List<BizEnrollment> byOrder = enrollmentMapper.selectList(
                        new LambdaQueryWrapper<BizEnrollment>().in(BizEnrollment::getOrderId, orderIds));
                if (byOrder != null) {
                    for (BizEnrollment en : byOrder) {
                        matched.put(en.getId(), en);
                    }
                }
            }
        }
        if (user.getPhone() != null && !user.getPhone().isBlank()) {
            List<BizEnrollment> byPhone = enrollmentMapper.selectList(
                    new LambdaQueryWrapper<BizEnrollment>()
                            .eq(BizEnrollment::getPhone, user.getPhone().trim()));
            if (byPhone != null) {
                for (BizEnrollment en : byPhone) {
                    matched.put(en.getId(), en);
                }
            }
        }
        if (student != null && student.getIdCardHash() != null && !student.getIdCardHash().isBlank()) {
            List<BizEnrollment> byIdHash = enrollmentMapper.selectList(
                    new LambdaQueryWrapper<BizEnrollment>()
                            .eq(BizEnrollment::getIdCardHash, student.getIdCardHash()));
            if (byIdHash != null) {
                for (BizEnrollment en : byIdHash) {
                    matched.put(en.getId(), en);
                }
            }
        }

        List<Map<String, Object>> out = new ArrayList<>(matched.size());
        for (BizEnrollment en : matched.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", en.getId());
            m.put("schoolId", en.getSchoolId());
            m.put("applicantName", en.getApplicantName());
            m.put("phoneMasked", en.getPhone() == null || en.getPhone().isBlank()
                    ? null : DevLogVerificationChannel.maskPhone(en.getPhone()));
            String idMasked = en.getIdCardMasked() != null && !en.getIdCardMasked().isBlank()
                    ? en.getIdCardMasked()
                    : AuthService.maskIdCard(en.getIdCard());
            m.put("idCardMasked", idMasked);
            m.put("source", en.getSource());
            m.put("status", en.getStatus());
            m.put("packageName", en.getPackageName());
            m.put("orderId", en.getOrderId());
            m.put("createTime", en.getCreateTime());
            out.add(m);
        }
        return out;
    }

    private List<Map<String, Object>> buildAppointments(@Nullable SysStudent student, @Nullable SysCoach coach) {
        Map<Long, BizAppointment> unique = new LinkedHashMap<>();
        if (student != null && student.getId() != null) {
            List<BizAppointment> rows = appointmentMapper.selectList(
                    new LambdaQueryWrapper<BizAppointment>()
                            .eq(BizAppointment::getStudentId, student.getId())
                            .orderByDesc(BizAppointment::getAppointmentTime));
            if (rows != null) {
                rows.forEach(r -> unique.put(r.getId(), r));
            }
        }
        if (coach != null && coach.getId() != null) {
            List<BizAppointment> rows = appointmentMapper.selectList(
                    new LambdaQueryWrapper<BizAppointment>()
                            .eq(BizAppointment::getCoachId, coach.getId())
                            .orderByDesc(BizAppointment::getAppointmentTime));
            if (rows != null) {
                rows.forEach(r -> unique.put(r.getId(), r));
            }
        }
        List<Map<String, Object>> out = new ArrayList<>(unique.size());
        for (BizAppointment a : unique.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("schoolId", a.getSchoolId());
            m.put("subjectType", a.getSubjectType());
            m.put("appointmentTime", a.getAppointmentTime());
            m.put("durationMinutes", a.getDurationMinutes());
            m.put("appointmentEndTime", a.getAppointmentEndTime());
            m.put("status", a.getStatus());
            m.put("remark", a.getRemark());
            m.put("createTime", a.getCreateTime());
            out.add(m);
        }
        return out;
    }

    private List<Map<String, Object>> buildTrainings(@Nullable SysStudent student, @Nullable SysCoach coach) {
        Map<Long, BizTraining> unique = new LinkedHashMap<>();
        if (student != null && student.getId() != null) {
            List<BizTraining> rows = trainingMapper.selectList(
                    new LambdaQueryWrapper<BizTraining>()
                            .eq(BizTraining::getStudentId, student.getId())
                            .orderByDesc(BizTraining::getTrainingDate));
            if (rows != null) {
                rows.forEach(r -> unique.put(r.getId(), r));
            }
        }
        if (coach != null && coach.getId() != null) {
            List<BizTraining> rows = trainingMapper.selectList(
                    new LambdaQueryWrapper<BizTraining>()
                            .eq(BizTraining::getCoachId, coach.getId())
                            .orderByDesc(BizTraining::getTrainingDate));
            if (rows != null) {
                rows.forEach(r -> unique.put(r.getId(), r));
            }
        }
        List<Map<String, Object>> out = new ArrayList<>(unique.size());
        for (BizTraining t : unique.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", t.getId());
            m.put("appointmentId", t.getAppointmentId());
            m.put("schoolId", t.getSchoolId());
            m.put("subjectType", t.getSubjectType());
            m.put("trainingDate", t.getTrainingDate());
            m.put("checkInTime", t.getCheckInTime());
            m.put("durationHours", t.getDurationHours());
            m.put("content", t.getContent());
            m.put("score", t.getScore());
            m.put("createTime", t.getCreateTime());
            out.add(m);
        }
        return out;
    }

    private List<Map<String, Object>> buildMockExams(Long userId) {
        List<BizMockExam> rows = mockExamMapper.selectList(
                new LambdaQueryWrapper<BizMockExam>()
                        .eq(BizMockExam::getUserId, userId)
                        .orderByDesc(BizMockExam::getCreateTime));
        List<Map<String, Object>> out = new ArrayList<>();
        if (rows != null) {
            for (BizMockExam e : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", e.getId());
                m.put("subject", e.getSubject());
                m.put("score", e.getScore());
                m.put("totalCount", e.getTotalCount());
                m.put("correctCount", e.getCorrectCount());
                m.put("durationSec", e.getDurationSec());
                m.put("createTime", e.getCreateTime());
                out.add(m);
            }
        }
        return out;
    }

    private byte[] buildZipPackage(
            Map<String, Object> profileJson,
            List<Map<String, Object>> enrollmentsJson,
            List<Map<String, Object>> appointmentsJson,
            List<Map<String, Object>> trainingsJson,
            List<Map<String, Object>> mockExamsJson,
            List<ConsentLogVO> consentsJson) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            writeJsonEntry(zos, "profile.json", profileJson);
            writeJsonEntry(zos, "enrollments.json", enrollmentsJson);
            writeJsonEntry(zos, "appointments.json", appointmentsJson);
            writeJsonEntry(zos, "trainings.json", trainingsJson);
            writeJsonEntry(zos, "mock_exams.json", mockExamsJson);
            writeJsonEntry(zos, "consents.json", consentsJson);
            zos.finish();
            return baos.toByteArray();
        } catch (IOException ex) {
            throw new BusinessException(500, "个人数据导出压缩包生成失败");
        }
    }

    private void writeJsonEntry(ZipOutputStream zos, String name, Object payload) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        zos.putNextEntry(entry);
        byte[] jsonBytes = objectMapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
        zos.write(jsonBytes);
        zos.closeEntry();
    }

    private static String truncate(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) {
            return s;
        }
        return s.substring(0, maxLen);
    }
}
