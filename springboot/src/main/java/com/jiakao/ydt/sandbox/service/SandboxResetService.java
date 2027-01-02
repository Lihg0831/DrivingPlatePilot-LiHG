package com.jiakao.ydt.sandbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.billing.entity.BizAgreementTemplate;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.chat.service.ChatGroupSyncService;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizCoachSchedule;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizExamRoute;
import com.jiakao.ydt.entity.BizExamVenue;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.BizVehicle;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysSchoolInviteCode;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.feedback.entity.BizPlatformFeedback;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackMapper;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizCoachScheduleMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamRouteMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.BizVehicleMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolInviteCodeMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.sandbox.config.SandboxProperties;
import com.jiakao.ydt.sandbox.dto.SandboxResetResultVO;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.studyplus.service.MultiLicenseQuestionSeedService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@code dev/demo} 沙箱一键重置与脱敏演示数据播种服务。
 *
 * <p>严格保留：{@code flyway_schema_history}、{@code sys_agent_model_config}、
 * {@code sys_ai_finops_config}、{@code sys_ai_model_pricing}、{@code biz_question}；
 * 重置 {@code sys_ai_rag_index_state} 单例行为 {@code IDLE}；
 * 严禁包含任何修改表结构的 DDL 语句。</p>
 */
@Slf4j
@Service
@Profile({"dev", "demo"})
@ConditionalOnProperty(prefix = "app.sandbox", name = "enabled", havingValue = "true", matchIfMissing = false)
public class SandboxResetService {

    public static final String DEMO_ADMIN_USERNAME = "demo_admin";
    public static final String DEMO_SCHOOL_USERNAME = "demo_school";
    public static final String DEMO_COACH_USERNAME = "demo_coach";
    public static final String DEMO_STUDENT_USERNAME = "demo_student";

    /**
     * 按子表 -> 父表顺序清空的沙箱业务/身份表清单（不包含任何保留表）。
     */
    public static final List<String> TABLES_TO_CLEAR = List.of(
            "biz_data_export_task",
            "biz_account_deletion_request",
            "sys_user_consent_log",
            "sys_legal_document",
            "biz_insurance_claim",
            "biz_insurance_policy",
            "biz_pass_rate_snapshot",
            "biz_ocr_task_log",
            "sys_sms_send_log",
            "biz_ai_eval_case_result",
            "biz_ai_eval_run",
            "biz_ai_usage_ledger",
            "biz_rag_question_index_map",
            "biz_knowledge_chunk",
            "biz_knowledge_document",
            "biz_chat_message_reaction",
            "biz_chat_message_archive",
            "biz_chat_message",
            "biz_chat_participant",
            "biz_chat_conversation",
            "biz_chat_guest_session",
            "biz_platform_feedback_reply",
            "biz_platform_feedback",
            "biz_ai_message",
            "biz_ai_conversation",
            "biz_ai_agent_run_archive",
            "biz_ai_agent_run",
            "biz_ai_review_insight",
            "biz_external_reminder_log",
            "biz_external_reminder_pref",
            "biz_alert_notification",
            "sys_alert_preference",
            "biz_school_ledger",
            "biz_refund_request",
            "biz_payment_transaction",
            "biz_training_agreement",
            "biz_tuition_bill",
            "biz_tuition_order",
            "biz_agreement_template",
            "biz_training_package",
            "biz_review_appeal",
            "biz_content_report",
            "biz_stage_review",
            "biz_review",
            "biz_student_transfer_request",
            "biz_training",
            "biz_appointment",
            "biz_vehicle",
            "biz_coach_leave",
            "biz_coach_schedule",
            "biz_exam_registration",
            "biz_exam_route",
            "biz_exam_venue",
            "biz_mock_exam_session",
            "biz_mock_exam",
            "biz_wrong_book",
            "biz_question_action",
            "biz_practice_progress",
            "biz_study_checkin",
            "biz_enrollment",
            "sys_school_invite_code",
            "sys_refresh_token",
            "sys_audit_log",
            "sys_media_file",
            "sys_student",
            "sys_coach",
            "sys_school",
            "sys_user"
    );

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final PasswordEncoder passwordEncoder;
    private final SandboxProperties sandboxProperties;
    private final SysUserMapper userMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;
    private final SysSchoolInviteCodeMapper inviteCodeMapper;
    private final BizQuestionMapper questionMapper;
    private final BizExamVenueMapper venueMapper;
    private final BizExamRouteMapper routeMapper;
    private final BizVehicleMapper vehicleMapper;
    private final BizCoachScheduleMapper coachScheduleMapper;
    private final BizTrainingPackageMapper packageMapper;
    private final BizAgreementTemplateMapper agreementTemplateMapper;
    private final BizEnrollmentMapper enrollmentMapper;
    private final BizTuitionOrderMapper tuitionOrderMapper;
    private final BizTuitionBillMapper tuitionBillMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final BizTrainingMapper trainingMapper;
    private final BizExamRegistrationMapper examRegistrationMapper;
    private final BizMockExamMapper mockExamMapper;
    private final BizWrongBookMapper wrongBookMapper;
    private final BizReviewMapper reviewMapper;
    private final BizPlatformFeedbackMapper feedbackMapper;
    private final MultiLicenseQuestionSeedService questionSeedService;
    private final PiiCryptoService piiCryptoService;
    private final ChatGroupSyncService chatGroupSyncService;
    private final ChatSessionEvictor chatSessionEvictor;
    private final CacheManager cacheManager;
    private final SandboxDemoPackageSeeder demoPackageSeeder;

    private final AtomicBoolean resetting = new AtomicBoolean(false);

    public SandboxResetService(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            PasswordEncoder passwordEncoder,
            SandboxProperties sandboxProperties,
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            SysSchoolInviteCodeMapper inviteCodeMapper,
            BizQuestionMapper questionMapper,
            BizExamVenueMapper venueMapper,
            BizExamRouteMapper routeMapper,
            BizVehicleMapper vehicleMapper,
            BizCoachScheduleMapper coachScheduleMapper,
            BizTrainingPackageMapper packageMapper,
            BizAgreementTemplateMapper agreementTemplateMapper,
            BizEnrollmentMapper enrollmentMapper,
            BizTuitionOrderMapper tuitionOrderMapper,
            BizTuitionBillMapper tuitionBillMapper,
            BizAppointmentMapper appointmentMapper,
            BizTrainingMapper trainingMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            BizMockExamMapper mockExamMapper,
            BizWrongBookMapper wrongBookMapper,
            BizReviewMapper reviewMapper,
            BizPlatformFeedbackMapper feedbackMapper,
            ObjectProvider<MultiLicenseQuestionSeedService> questionSeedServiceProvider,
            ObjectProvider<PiiCryptoService> piiCryptoServiceProvider,
            ObjectProvider<ChatGroupSyncService> chatGroupSyncServiceProvider,
            ObjectProvider<ChatSessionEvictor> chatSessionEvictorProvider,
            ObjectProvider<CacheManager> cacheManagerProvider) {
        this(
                jdbcTemplate, transactionManager, passwordEncoder, sandboxProperties,
                userMapper, schoolMapper, coachMapper, studentMapper, inviteCodeMapper,
                questionMapper, venueMapper, routeMapper, vehicleMapper, coachScheduleMapper,
                packageMapper, agreementTemplateMapper, enrollmentMapper, tuitionOrderMapper,
                tuitionBillMapper, appointmentMapper, trainingMapper, examRegistrationMapper,
                mockExamMapper, wrongBookMapper, reviewMapper, feedbackMapper,
                questionSeedServiceProvider, piiCryptoServiceProvider, chatGroupSyncServiceProvider,
                chatSessionEvictorProvider, cacheManagerProvider, null);
    }

    @Autowired
    public SandboxResetService(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            PasswordEncoder passwordEncoder,
            SandboxProperties sandboxProperties,
            SysUserMapper userMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            SysSchoolInviteCodeMapper inviteCodeMapper,
            BizQuestionMapper questionMapper,
            BizExamVenueMapper venueMapper,
            BizExamRouteMapper routeMapper,
            BizVehicleMapper vehicleMapper,
            BizCoachScheduleMapper coachScheduleMapper,
            BizTrainingPackageMapper packageMapper,
            BizAgreementTemplateMapper agreementTemplateMapper,
            BizEnrollmentMapper enrollmentMapper,
            BizTuitionOrderMapper tuitionOrderMapper,
            BizTuitionBillMapper tuitionBillMapper,
            BizAppointmentMapper appointmentMapper,
            BizTrainingMapper trainingMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            BizMockExamMapper mockExamMapper,
            BizWrongBookMapper wrongBookMapper,
            BizReviewMapper reviewMapper,
            BizPlatformFeedbackMapper feedbackMapper,
            ObjectProvider<MultiLicenseQuestionSeedService> questionSeedServiceProvider,
            ObjectProvider<PiiCryptoService> piiCryptoServiceProvider,
            ObjectProvider<ChatGroupSyncService> chatGroupSyncServiceProvider,
            ObjectProvider<ChatSessionEvictor> chatSessionEvictorProvider,
            ObjectProvider<CacheManager> cacheManagerProvider,
            ObjectProvider<SandboxDemoPackageSeeder> demoPackageSeederProvider) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate");
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder");
        this.sandboxProperties = Objects.requireNonNull(sandboxProperties, "sandboxProperties");
        this.userMapper = userMapper;
        this.schoolMapper = schoolMapper;
        this.coachMapper = coachMapper;
        this.studentMapper = studentMapper;
        this.inviteCodeMapper = inviteCodeMapper;
        this.questionMapper = questionMapper;
        this.venueMapper = venueMapper;
        this.routeMapper = routeMapper;
        this.vehicleMapper = vehicleMapper;
        this.coachScheduleMapper = coachScheduleMapper;
        this.packageMapper = packageMapper;
        this.agreementTemplateMapper = agreementTemplateMapper;
        this.enrollmentMapper = enrollmentMapper;
        this.tuitionOrderMapper = tuitionOrderMapper;
        this.tuitionBillMapper = tuitionBillMapper;
        this.appointmentMapper = appointmentMapper;
        this.trainingMapper = trainingMapper;
        this.examRegistrationMapper = examRegistrationMapper;
        this.mockExamMapper = mockExamMapper;
        this.wrongBookMapper = wrongBookMapper;
        this.reviewMapper = reviewMapper;
        this.feedbackMapper = feedbackMapper;
        this.questionSeedService = questionSeedServiceProvider == null ? null : questionSeedServiceProvider.getIfAvailable();
        PiiCryptoService crypto = piiCryptoServiceProvider == null ? null : piiCryptoServiceProvider.getIfAvailable();
        this.piiCryptoService = crypto == null ? PiiCryptoService.noKeyFallback() : crypto;
        this.chatGroupSyncService = chatGroupSyncServiceProvider == null ? null : chatGroupSyncServiceProvider.getIfAvailable();
        this.chatSessionEvictor = chatSessionEvictorProvider == null ? null : chatSessionEvictorProvider.getIfAvailable();
        this.cacheManager = cacheManagerProvider == null ? null : cacheManagerProvider.getIfAvailable();
        this.demoPackageSeeder = demoPackageSeederProvider == null ? null : demoPackageSeederProvider.getIfAvailable();
    }

    public boolean isResetInProgress() {
        return resetting.get();
    }

    public SandboxResetResultVO resetSandbox() {
        if (!resetting.compareAndSet(false, true)) {
            throw new BusinessException(409, "沙箱重置正在进行中，请稍后再试");
        }
        long startNanos = System.nanoTime();
        try {
            Set<String> existingTables = resolveExistingTables();
            List<String> identityKeysToEvict = collectActiveIdentityKeys(existingTables);

            SeedCounts counts = transactionTemplate.execute(status -> {
                int cleared = clearBusinessAndIdentityTables(existingTables);
                resetRagIndexStateSingleton(existingTables);
                ensureQuestionsPresent(existingTables);
                return seedDemoBaseline(existingTables);
            });

            if (counts != null && chatGroupSyncService != null
                    && existingTables.contains("biz_chat_conversation")
                    && existingTables.contains("biz_chat_participant")) {
                for (Long schoolId : counts.schoolIds()) {
                    try {
                        chatGroupSyncService.syncSchoolCoachGroup(schoolId);
                    } catch (RuntimeException ex) {
                        log.warn("sandbox_sync_school_group_failed schoolId={} err={}", schoolId, ex.getMessage());
                    }
                }
                for (Long coachId : counts.coachIds()) {
                    try {
                        chatGroupSyncService.syncCoachStudentGroup(coachId);
                    } catch (RuntimeException ex) {
                        log.warn("sandbox_sync_coach_group_failed coachId={} err={}", coachId, ex.getMessage());
                    }
                }
            }

            evictAllCaches();
            evictWebSocketSessions(identityKeysToEvict);

            long durationMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            return SandboxResetResultVO.builder()
                    .reset(true)
                    .clearedTables(counts == null ? 0 : counts.clearedTables())
                    .preservedQuestionCount(counts == null ? 0 : counts.preservedQuestionCount())
                    .seededUsers(counts == null ? 0 : counts.seededUsers())
                    .seededSchools(counts == null ? 0 : counts.seededSchools())
                    .seededCoaches(counts == null ? 0 : counts.seededCoaches())
                    .seededStudents(counts == null ? 0 : counts.seededStudents())
                    .durationMs(durationMs)
                    .message("沙箱演示数据已重置为脱敏基线，Flyway 迁移历史与模型配置已保留")
                    .build();
        } finally {
            resetting.set(false);
        }
    }

    /**
     * 若当前沙箱库尚未包含演示基础账号，则在并发安全前提下补种一套完整脱敏基线。
     */
    public void ensureDemoBaselineIfEmpty() {
        Long userCount = userMapper.selectCount(null);
        if (userCount != null && userCount > 0) {
            return;
        }
        resetSandbox();
    }

    private Set<String> resolveExistingTables() {
        Set<String> tables = new HashSet<>();
        DataSource ds = jdbcTemplate.getDataSource();
        if (ds == null) {
            return tables;
        }
        try (Connection conn = ds.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String catalog = conn.getCatalog();
            try (ResultSet rs = meta.getTables(catalog, null, "%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    String name = rs.getString("TABLE_NAME");
                    if (name != null) {
                        tables.add(name.toLowerCase(Locale.ROOT));
                    }
                }
            }
        } catch (Exception ex) {
            log.warn("sandbox_list_tables_failed err={}", ex.getMessage());
        }
        return tables;
    }

    private List<String> collectActiveIdentityKeys(Set<String> existingTables) {
        List<String> keys = new ArrayList<>();
        if (existingTables.contains("sys_user")) {
            try {
                List<Long> userIds = jdbcTemplate.queryForList("SELECT id FROM sys_user", Long.class);
                for (Long uid : userIds) {
                    if (uid != null) {
                        keys.add("USER:" + uid);
                    }
                }
            } catch (RuntimeException ex) {
                log.debug("sandbox_collect_user_keys_ignored err={}", ex.getMessage());
            }
        }
        if (existingTables.contains("biz_chat_guest_session")) {
            try {
                List<Long> guestIds = jdbcTemplate.queryForList("SELECT id FROM biz_chat_guest_session", Long.class);
                for (Long gid : guestIds) {
                    if (gid != null) {
                        keys.add("GUEST:" + gid);
                    }
                }
            } catch (RuntimeException ex) {
                log.debug("sandbox_collect_guest_keys_ignored err={}", ex.getMessage());
            }
        }
        return keys;
    }

    private int clearBusinessAndIdentityTables(Set<String> existingTables) {
        int cleared = 0;
        for (String table : TABLES_TO_CLEAR) {
            if (existingTables.contains(table.toLowerCase(Locale.ROOT))) {
                jdbcTemplate.execute("DELETE FROM " + table);
                cleared++;
            }
        }
        return cleared;
    }

    private void resetRagIndexStateSingleton(Set<String> existingTables) {
        if (!existingTables.contains("sys_ai_rag_index_state")) {
            return;
        }
        int updated = jdbcTemplate.update("""
                UPDATE sys_ai_rag_index_state
                SET status = 'IDLE',
                    running = 0,
                    last_subject = NULL,
                    last_rebuild = 0,
                    source_count = 0,
                    processed_count = 0,
                    indexed_count = 0,
                    skipped_count = 0,
                    deleted_count = 0,
                    pending_sync_count = 0,
                    failed_count = 0,
                    duration_ms = 0,
                    first_failure = NULL,
                    last_started_at = NULL,
                    last_completed_at = NULL
                WHERE id = 1
                """);
        if (updated == 0) {
            jdbcTemplate.update(
                    "INSERT INTO sys_ai_rag_index_state (id, collection_name, status) VALUES (1, 'ydt_driving_knowledge', 'IDLE')");
        }
    }

    private int ensureQuestionsPresent(Set<String> existingTables) {
        if (!existingTables.contains("biz_question")) {
            return 0;
        }
        Long count = questionMapper.selectCount(null);
        if ((count == null || count == 0L) && questionSeedService != null) {
            questionSeedService.seedBuiltinQuestions();
            count = questionMapper.selectCount(null);
        }
        return count == null ? 0 : count.intValue();
    }

    private SeedCounts seedDemoBaseline(Set<String> existingTables) {
        LocalDateTime now = LocalDateTime.now();
        String encodedPassword = passwordEncoder.encode(sandboxProperties.getDemoPassword());
        int cleared = 0;
        for (String table : TABLES_TO_CLEAR) {
            if (existingTables.contains(table.toLowerCase(Locale.ROOT))) {
                cleared++;
            }
        }

        int preservedQuestionCount = 0;
        if (existingTables.contains("biz_question")) {
            Long qCount = questionMapper.selectCount(null);
            preservedQuestionCount = qCount == null ? 0 : qCount.intValue();
        }

        // 1. Users (Admin + 2 Schools + 3 Coaches + 4 Students = 10 users)
        SysUser adminUser = insertUser(DEMO_ADMIN_USERNAME, encodedPassword, "演示管理员",
                "13800000001", "demo_admin@sandbox.local", Roles.ADMIN, null, now);

        SysUser schoolUser1 = insertUser(DEMO_SCHOOL_USERNAME, encodedPassword, "南湖示范驾校",
                "027-88001001", "school1@sandbox.local", Roles.SCHOOL, null, now);
        SysUser schoolUser2 = insertUser("demo_school_2", encodedPassword, "光谷星途驾校",
                "027-88001002", "school2@sandbox.local", Roles.SCHOOL, null, now);

        // 2. Two demo schools
        SysSchool school1 = insertSchool(
                schoolUser1.getId(),
                "武汉南湖示范驾校",
                "南湖示范",
                "武汉市",
                "DEMO-4201001",
                "武汉市洪山区南湖大道168号",
                "张校长",
                "027-88001001",
                "school1@sandbox.local",
                "周一至周日 08:00-18:30",
                new BigDecimal("3280.00"),
                new BigDecimal("3680.00"),
                adminUser.getId(),
                now);
        SysSchool school2 = insertSchool(
                schoolUser2.getId(),
                "武汉光谷星途驾校",
                "光谷星途",
                "武汉市",
                "DEMO-4201002",
                "武汉市东湖高新区光谷大道120号",
                "李校长",
                "027-88001002",
                "school2@sandbox.local",
                "周一至周日 08:00-19:00",
                new BigDecimal("2980.00"),
                new BigDecimal("3380.00"),
                adminUser.getId(),
                now);

        schoolUser1.setSchoolId(school1.getId());
        userMapper.updateById(schoolUser1);
        schoolUser2.setSchoolId(school2.getId());
        userMapper.updateById(schoolUser2);

        // 3. Three coaches
        SysUser coachUser1 = insertUser(DEMO_COACH_USERNAME, encodedPassword, "陈金牌教练",
                "13800001001", "coach1@sandbox.local", Roles.COACH, school1.getId(), now);
        SysUser coachUser2 = insertUser("demo_coach_2", encodedPassword, "刘耐心教练",
                "13800001002", "coach2@sandbox.local", Roles.COACH, school1.getId(), now);
        SysUser coachUser3 = insertUser("demo_coach_3", encodedPassword, "王严选教练",
                "13800001003", "coach3@sandbox.local", Roles.COACH, school2.getId(), now);

        SysCoach coach1 = insertCoach(coachUser1.getId(), school1.getId(), "JL-4201-001",
                "C1/C2 科目二三全能", "10年安全带教经验，倒车入库与坡道定点通过率96%。", adminUser.getId(), now);
        SysCoach coach2 = insertCoach(coachUser2.getId(), school1.getId(), "JL-4201-002",
                "C2 自动挡专项", "擅长零基础学员心理疏导与科三灯光路口模拟。", adminUser.getId(), now);
        SysCoach coach3 = insertCoach(coachUser3.getId(), school2.getId(), "JL-4201-003",
                "C1 科目三实操", "考场路线实景带教，精准纠偏。", adminUser.getId(), now);

        // 4. Four students
        SysUser stuUser1 = insertUser(DEMO_STUDENT_USERNAME, encodedPassword, "林小通",
                "13900002001", "student1@sandbox.local", Roles.STUDENT, school1.getId(), now);
        SysUser stuUser2 = insertUser("demo_student_2", encodedPassword, "周学霸",
                "13900002002", "student2@sandbox.local", Roles.STUDENT, school1.getId(), now);
        SysUser stuUser3 = insertUser("demo_student_3", encodedPassword, "吴勤奋",
                "13900002003", "student3@sandbox.local", Roles.STUDENT, school1.getId(), now);
        SysUser stuUser4 = insertUser("demo_student_4", encodedPassword, "郑新芽",
                "13900002004", "student4@sandbox.local", Roles.STUDENT, school2.getId(), now);

        LocalDate today = LocalDate.now();
        SysStudent student1 = insertStudent(stuUser1.getId(), school1.getId(), coach1.getId(),
                "42010220000101001X", today.minusDays(35), 2, today.minusDays(20), now);
        SysStudent student2 = insertStudent(stuUser2.getId(), school1.getId(), coach1.getId(),
                "42010220000202002X", today.minusDays(90), 5, today.minusDays(75), now);
        SysStudent student3 = insertStudent(stuUser3.getId(), school1.getId(), coach2.getId(),
                "42010220000303003X", today.minusDays(45), 3, today.minusDays(30), now);
        SysStudent student4 = insertStudent(stuUser4.getId(), school2.getId(), coach3.getId(),
                "42010220000404004X", today.minusDays(10), 1, null, now);

        // 5. Invite code
        if (existingTables.contains("sys_school_invite_code") && inviteCodeMapper != null) {
            SysSchoolInviteCode code = new SysSchoolInviteCode();
            code.setSchoolId(school1.getId());
            code.setCode("DEMO2027");
            code.setMaxUses(20);
            code.setUsedCount(1);
            code.setExpiresAt(now.plusDays(90));
            code.setStatus(1);
            code.setCreatedBy(schoolUser1.getId());
            code.setCreateTime(now);
            inviteCodeMapper.insert(code);
        }

        // 6. Venues & routes
        Long venue1Id = null;
        if (existingTables.contains("biz_exam_venue") && venueMapper != null) {
            BizExamVenue v1 = new BizExamVenue();
            v1.setName("武汉八分山示范考场");
            v1.setAddress("武汉市江夏区黄家湖大道");
            v1.setPhone("027-59595537");
            v1.setRegion("江夏区");
            v1.setLatitude(new BigDecimal("30.368363"));
            v1.setLongitude(new BigDecimal("114.300485"));
            v1.setRemark("科目二三考试场地");
            v1.setCreateTime(now);
            venueMapper.insert(v1);
            venue1Id = v1.getId();

            BizExamVenue v2 = new BizExamVenue();
            v2.setName("武汉光谷智慧考场");
            v2.setAddress("武汉市东湖高新区光谷大道");
            v2.setPhone("027-87001122");
            v2.setRegion("东湖高新区");
            v2.setLatitude(new BigDecimal("30.465889"));
            v2.setLongitude(new BigDecimal("114.122242"));
            v2.setRemark("科目二全项电子考场");
            v2.setCreateTime(now);
            venueMapper.insert(v2);

            if (existingTables.contains("biz_exam_route") && routeMapper != null) {
                BizExamRoute r1 = new BizExamRoute();
                r1.setVenueId(v1.getId());
                r1.setRouteName("八分山科三 1 号线");
                r1.setRouteDesc("出考场右转进入主干道，注意学校区域礼让与百米加减档点位。");
                r1.setSortOrder(1);
                r1.setCreateTime(now);
                routeMapper.insert(r1);

                BizExamRoute r2 = new BizExamRoute();
                r2.setVenueId(v2.getId());
                r2.setRouteName("光谷科二模拟线");
                r2.setRouteDesc("倒车入库 -> 侧方停车 -> 坡道定点 -> 直角转弯 -> 曲线行驶。");
                r2.setSortOrder(1);
                r2.setCreateTime(now);
                routeMapper.insert(r2);
            }
        }

        // 7. Vehicles & schedules
        Long vehicle1Id = null;
        if (existingTables.contains("biz_vehicle") && vehicleMapper != null) {
            BizVehicle veh1 = new BizVehicle();
            veh1.setSchoolId(school1.getId());
            veh1.setPlateNo("鄂A·DEMO1学");
            veh1.setModelName("大众朗逸手动教练车");
            veh1.setTransmissionType("C1");
            veh1.setCoachId(coach1.getId());
            veh1.setStatus("AVAILABLE");
            veh1.setInspectionExpireDate(today.plusMonths(8));
            veh1.setInsuranceExpireDate(today.plusMonths(6));
            veh1.setCreateTime(now);
            veh1.setUpdateTime(now);
            vehicleMapper.insert(veh1);
            vehicle1Id = veh1.getId();

            BizVehicle veh2 = new BizVehicle();
            veh2.setSchoolId(school1.getId());
            veh2.setPlateNo("鄂A·DEMO2学");
            veh2.setModelName("大众宝来自动教练车");
            veh2.setTransmissionType("C2");
            veh2.setCoachId(coach2.getId());
            veh2.setStatus("AVAILABLE");
            veh2.setInspectionExpireDate(today.plusMonths(10));
            veh2.setInsuranceExpireDate(today.plusMonths(9));
            veh2.setCreateTime(now);
            veh2.setUpdateTime(now);
            vehicleMapper.insert(veh2);
        }

        if (existingTables.contains("biz_coach_schedule") && coachScheduleMapper != null) {
            for (int dow = 1; dow <= 5; dow++) {
                BizCoachSchedule sc = new BizCoachSchedule();
                sc.setSchoolId(school1.getId());
                sc.setCoachId(coach1.getId());
                sc.setDayOfWeek(dow);
                sc.setStartTime(LocalTime.of(8, 30));
                sc.setEndTime(LocalTime.of(17, 30));
                sc.setSlotMinutes(120);
                sc.setEnabled(1);
                sc.setCreateTime(now);
                sc.setUpdateTime(now);
                coachScheduleMapper.insert(sc);
            }
        }

        // 8. Packages, agreement template, enrollment, order & bill
        Long pkg1Id = null;
        if (existingTables.contains("biz_training_package") && packageMapper != null) {
            BizTrainingPackage p1 = new BizTrainingPackage();
            p1.setSchoolId(school1.getId());
            p1.setPackageCode("DEMO-C1-STD");
            p1.setName("C1 畅学标准班");
            p1.setLicenseType("C1");
            p1.setTrainingMode("STANDARD");
            p1.setPrice(new BigDecimal("3280.00"));
            p1.setOriginalPrice(new BigDecimal("3680.00"));
            p1.setAllowInstallment(1);
            p1.setInstallmentPlanJson("[{\"phaseNo\":1,\"title\":\"首期定金\",\"ratio\":0.5,\"dueDays\":0},{\"phaseNo\":2,\"title\":\"科二前尾款\",\"ratio\":0.5,\"dueDays\":30}]");
            p1.setIncludedHours(new BigDecimal("40.0"));
            p1.setFeaturesJson("[\"一费到底\",\"专车接送\",\"含模拟测试\"]");
            p1.setDescription("适合在校学生与上班族的 C1 全科班型，支持分期缴费。");
            p1.setSortOrder(1);
            p1.setStatus("ACTIVE");
            p1.setDeleted(0);
            p1.setCreateTime(now);
            p1.setUpdateTime(now);
            packageMapper.insert(p1);
            pkg1Id = p1.getId();

            BizTrainingPackage p2 = new BizTrainingPackage();
            p2.setSchoolId(school1.getId());
            p2.setPackageCode("DEMO-C2-VIP");
            p2.setName("C2 尊享无忧班");
            p2.setLicenseType("C2");
            p2.setTrainingMode("VIP");
            p2.setPrice(new BigDecimal("3980.00"));
            p2.setOriginalPrice(new BigDecimal("4380.00"));
            p2.setAllowInstallment(0);
            p2.setIncludedHours(new BigDecimal("48.0"));
            p2.setFeaturesJson("[\"一人一车\",\"周末优先排班\",\"补考险\"]");
            p2.setDescription("自动挡 VIP 一对一排课方案。");
            p2.setSortOrder(2);
            p2.setStatus("ACTIVE");
            p2.setDeleted(0);
            p2.setCreateTime(now);
            p2.setUpdateTime(now);
            packageMapper.insert(p2);
        }

        if (existingTables.contains("biz_agreement_template") && agreementTemplateMapper != null) {
            BizAgreementTemplate tpl = new BizAgreementTemplate();
            tpl.setSchoolId(0L);
            tpl.setTitle("机动车驾驶培训电子服务协议（示范版）");
            tpl.setVersion("v1.0");
            tpl.setContentHtml("<p>甲方：{{schoolName}}；乙方：{{studentName}}；班型：{{packageName}}（¥{{totalAmount}}）。双方依约履行实操培训与费用透明约定。</p>");
            tpl.setIsDefault(1);
            tpl.setStatus("ACTIVE");
            tpl.setCreateTime(now);
            tpl.setUpdateTime(now);
            agreementTemplateMapper.insert(tpl);
        }

        Long enrollmentId = null;
        if (existingTables.contains("biz_enrollment") && enrollmentMapper != null) {
            PiiCryptoService.ProtectedIdCard protectedId = piiCryptoService.protectIdCard(
                    "42010220000101001X", PiiCryptoService.AAD_ENROLLMENT);
            BizEnrollment en = new BizEnrollment();
            en.setSchoolId(school1.getId());
            en.setApplicantName("林小通");
            en.setPhone("13900002001");
            en.setIdCard(protectedId.masked());
            en.setIdCardCipher(protectedId.cipher());
            en.setIdCardHash(protectedId.hash());
            en.setIdCardMasked(protectedId.masked());
            en.setSource("沙箱演示种子");
            en.setStatus("APPROVED");
            en.setPackageName("C1 畅学标准班");
            en.setHandlerUserId(schoolUser1.getId());
            en.setCreateTime(now);
            en.setUpdateTime(now);
            enrollmentMapper.insert(en);
            enrollmentId = en.getId();
        }

        if (pkg1Id != null && existingTables.contains("biz_tuition_order") && tuitionOrderMapper != null) {
            BizTuitionOrder order = new BizTuitionOrder();
            order.setOrderNo("ORD-DEMO-202701");
            order.setSchoolId(school1.getId());
            order.setPackageId(pkg1Id);
            order.setPackageName("C1 畅学标准班");
            order.setLicenseType("C1");
            order.setCoachId(coach1.getId());
            order.setStudentUserId(stuUser1.getId());
            order.setStudentId(student1.getId());
            order.setEnrollmentId(enrollmentId);
            order.setApplicantName("林小通");
            order.setPhone("13900002001");
            order.setEmail("student1@sandbox.local");
            order.setPaymentMode("FULL");
            order.setTotalAmount(new BigDecimal("3280.00"));
            order.setPaidAmount(new BigDecimal("3280.00"));
            order.setRefundedAmount(BigDecimal.ZERO);
            order.setPlatformFeeRate(BigDecimal.ZERO);
            order.setStatus("PAID");
            order.setAutoEnrolled(1);
            order.setPaidAt(now.minusDays(34));
            order.setCreateTime(now.minusDays(35));
            order.setUpdateTime(now.minusDays(34));
            tuitionOrderMapper.insert(order);

            if (existingTables.contains("biz_tuition_bill") && tuitionBillMapper != null) {
                BizTuitionBill bill = new BizTuitionBill();
                bill.setBillNo("BILL-DEMO-202701-1");
                bill.setOrderId(order.getId());
                bill.setSchoolId(school1.getId());
                bill.setStudentUserId(stuUser1.getId());
                bill.setPhaseNo(1);
                bill.setPhaseTitle("全款学费");
                bill.setAmount(new BigDecimal("3280.00"));
                bill.setPaidAmount(new BigDecimal("3280.00"));
                bill.setRefundedAmount(BigDecimal.ZERO);
                bill.setDueDate(today.minusDays(34));
                bill.setStatus("PAID");
                bill.setPaidAt(now.minusDays(34));
                bill.setCreateTime(now.minusDays(35));
                bill.setUpdateTime(now.minusDays(34));
                tuitionBillMapper.insert(bill);
            }
        }

        // 9. Appointments & training
        Long completedApptId = null;
        if (existingTables.contains("biz_appointment") && appointmentMapper != null) {
            LocalDateTime pastStart = now.minusDays(3).withHour(9).withMinute(0).withSecond(0).withNano(0);
            BizAppointment pastAppt = new BizAppointment();
            pastAppt.setSchoolId(school1.getId());
            pastAppt.setStudentId(student1.getId());
            pastAppt.setCoachId(coach1.getId());
            pastAppt.setSubjectType("SUBJECT2");
            pastAppt.setAppointmentTime(pastStart);
            pastAppt.setDurationMinutes(120);
            pastAppt.setAppointmentEndTime(pastStart.plusMinutes(120));
            pastAppt.setVehicleId(vehicle1Id);
            pastAppt.setStatus("COMPLETED");
            pastAppt.setRemark("倒车入库与侧方停车强化");
            pastAppt.setCreateTime(now.minusDays(5));
            pastAppt.setUpdateTime(now.minusDays(3));
            appointmentMapper.insert(pastAppt);
            completedApptId = pastAppt.getId();

            LocalDateTime nextStart = now.plusDays(1).withHour(14).withMinute(0).withSecond(0).withNano(0);
            BizAppointment upcomingAppt = new BizAppointment();
            upcomingAppt.setSchoolId(school1.getId());
            upcomingAppt.setStudentId(student1.getId());
            upcomingAppt.setCoachId(coach1.getId());
            upcomingAppt.setSubjectType("SUBJECT2");
            upcomingAppt.setAppointmentTime(nextStart);
            upcomingAppt.setDurationMinutes(120);
            upcomingAppt.setAppointmentEndTime(nextStart.plusMinutes(120));
            upcomingAppt.setVehicleId(vehicle1Id);
            upcomingAppt.setStatus("BOOKED");
            upcomingAppt.setRemark("坡道定点起步专项训练");
            upcomingAppt.setCreateTime(now);
            upcomingAppt.setUpdateTime(now);
            appointmentMapper.insert(upcomingAppt);
        }

        if (existingTables.contains("biz_training") && trainingMapper != null) {
            BizTraining tr = new BizTraining();
            tr.setAppointmentId(completedApptId);
            tr.setSchoolId(school1.getId());
            tr.setStudentId(student1.getId());
            tr.setCoachId(coach1.getId());
            tr.setSubjectType("SUBJECT2");
            tr.setTrainingDate(today.minusDays(3));
            tr.setCheckInTime(now.minusDays(3).withHour(9).withMinute(5));
            tr.setDurationHours(new BigDecimal("2.0"));
            tr.setContent("倒车入库左右库点位稳定，侧方停车一次入位。");
            tr.setScore(92);
            tr.setCreateTime(now.minusDays(3));
            trainingMapper.insert(tr);
        }

        // 10. Exam registration
        if (venue1Id != null && existingTables.contains("biz_exam_registration") && examRegistrationMapper != null) {
            BizExamRegistration reg = new BizExamRegistration();
            reg.setSchoolId(school1.getId());
            reg.setStudentId(student1.getId());
            reg.setVenueId(venue1Id);
            reg.setExamSubject("SUBJECT1");
            reg.setExamDate(today.minusDays(20));
            reg.setStatus("PASSED");
            reg.setExamScore(96);
            reg.setRemark("科目一顺利通过");
            reg.setOfficialBookingStatus("BOOKED");
            reg.setOfficialReceiptNo("12123-DEMO-001");
            reg.setOfficialBookedAt(now.minusDays(25));
            reg.setCreateTime(now.minusDays(26));
            reg.setUpdateTime(now.minusDays(20));
            examRegistrationMapper.insert(reg);
        }

        // 11. Mock exam & wrong book
        if (existingTables.contains("biz_mock_exam") && mockExamMapper != null) {
            BizMockExam me = new BizMockExam();
            me.setUserId(stuUser1.getId());
            me.setSubject(1);
            me.setScore(94);
            me.setTotalCount(100);
            me.setCorrectCount(94);
            me.setDurationSec(1320);
            me.setDetailJson("[]");
            me.setCreateTime(now.minusDays(2));
            mockExamMapper.insert(me);
        }

        if (existingTables.contains("biz_wrong_book") && existingTables.contains("biz_question") && wrongBookMapper != null) {
            List<BizQuestion> sampleQuestions = questionMapper.selectList(
                    new LambdaQueryWrapper<BizQuestion>().orderByAsc(BizQuestion::getId).last("LIMIT 2"));
            for (BizQuestion q : sampleQuestions) {
                if (q != null && q.getId() != null && q.getAnswer() != null) {
                    BizWrongBook wb = new BizWrongBook();
                    wb.setUserId(stuUser1.getId());
                    wb.setQuestionId(q.getId());
                    wb.setWrongTimes(1);
                    wb.setLastWrongAnswer("A".equalsIgnoreCase(q.getAnswer()) ? "B" : "A");
                    wb.setCorrectAnswer(q.getAnswer());
                    wb.setLastWrongAt(now.minusDays(1));
                    wb.setCreateTime(now.minusDays(1));
                    wrongBookMapper.insert(wb);
                }
            }
        }

        // 12. Review (student2 graduated at stage 5)
        if (existingTables.contains("biz_review") && reviewMapper != null) {
            BizReview rev = new BizReview();
            rev.setStudentUserId(stuUser2.getId());
            rev.setSchoolId(school1.getId());
            rev.setCoachId(coach1.getId());
            rev.setSchoolStars(5);
            rev.setCoachStars(5);
            rev.setContent("教练带教细致耐心，约车流程透明顺畅，科目二三一次通过！");
            rev.setHidden(0);
            rev.setCreateTime(now.minusDays(5));
            reviewMapper.insert(rev);
        }

        // 13. Platform feedback
        if (existingTables.contains("biz_platform_feedback") && feedbackMapper != null) {
            BizPlatformFeedback fb = new BizPlatformFeedback();
            fb.setSubmitterUserId(stuUser1.getId());
            fb.setSubmitterRole(Roles.STUDENT);
            fb.setSchoolId(school1.getId());
            fb.setCategory("FEATURE_SUGGESTION");
            fb.setUrgency("NORMAL");
            fb.setTitle("希望科二点位模拟增加语音节奏提示");
            fb.setContent("倒车入库和侧方停车如果能搭配口诀语音提示，记忆会更直观。");
            fb.setStatus("SUBMITTED");
            fb.setUnreadByAdmin(1);
            fb.setUnreadBySubmitter(0);
            fb.setCreateTime(now.minusHours(6));
            fb.setUpdateTime(now.minusHours(6));
            feedbackMapper.insert(fb);
        }

        if (demoPackageSeeder != null) {
            demoPackageSeeder.seedDuringSandboxReset(
                    List.of(school1.getId(), school2.getId()),
                    adminUser.getId(),
                    existingTables,
                    now);
        }

        return new SeedCounts(
                cleared,
                preservedQuestionCount,
                10,
                2,
                3,
                4,
                List.of(school1.getId(), school2.getId()),
                List.of(coach1.getId(), coach2.getId(), coach3.getId())
        );
    }

    private SysUser insertUser(
            String username,
            String encodedPassword,
            String nickname,
            String phone,
            String email,
            String roleCode,
            Long schoolId,
            LocalDateTime now) {
        SysUser u = new SysUser();
        u.setUsername(username);
        u.setPassword(encodedPassword);
        u.setNickname(nickname);
        u.setPhone(phone);
        u.setEmail(email);
        u.setRoleCode(roleCode);
        u.setSchoolId(schoolId);
        u.setStatus(1);
        u.setTokenVersion(0);
        u.setCreateTime(now);
        u.setUpdateTime(now);
        userMapper.insert(u);
        return u;
    }

    private SysSchool insertSchool(
            Long userId,
            String name,
            String shortName,
            String city,
            String licenseNo,
            String address,
            String contactName,
            String contactPhone,
            String contactEmail,
            String workHours,
            BigDecimal priceC1,
            BigDecimal priceC2,
            Long auditedBy,
            LocalDateTime now) {
        SysSchool s = new SysSchool();
        s.setUserId(userId);
        s.setName(name);
        s.setShortName(shortName);
        s.setCity(city);
        s.setLicenseNo(licenseNo);
        s.setAddress(address);
        s.setContactName(contactName);
        s.setContactPhone(contactPhone);
        s.setContactEmail(contactEmail);
        s.setWorkHours(workHours);
        s.setPriceC1(priceC1);
        s.setPriceC2(priceC2);
        s.setStatus(1);
        s.setAuditStatus("APPROVED");
        s.setAuditedBy(auditedBy);
        s.setAuditedAt(now);
        s.setMinHoursSubject2(new BigDecimal("16.0"));
        s.setMinHoursSubject3(new BigDecimal("24.0"));
        s.setStrictHoursEnforcement(0);
        s.setCreateTime(now);
        s.setUpdateTime(now);
        schoolMapper.insert(s);
        return s;
    }

    private SysCoach insertCoach(
            Long userId,
            Long schoolId,
            String licenseNo,
            String specialty,
            String intro,
            Long auditedBy,
            LocalDateTime now) {
        SysCoach c = new SysCoach();
        c.setUserId(userId);
        c.setSchoolId(schoolId);
        c.setLicenseNo(licenseNo);
        c.setSpecialty(specialty);
        c.setIntro(intro);
        c.setAuditStatus("APPROVED");
        c.setAuditedBy(auditedBy);
        c.setAuditedAt(now);
        c.setCreateTime(now);
        coachMapper.insert(c);
        return c;
    }

    private SysStudent insertStudent(
            Long userId,
            Long schoolId,
            Long coachId,
            String rawIdCard,
            LocalDate enrollDate,
            int learningStage,
            LocalDate permitIssueDate,
            LocalDateTime now) {
        PiiCryptoService.ProtectedIdCard protectedId = piiCryptoService.protectIdCard(
                rawIdCard, PiiCryptoService.AAD_STUDENT);
        SysStudent st = new SysStudent();
        st.setUserId(userId);
        st.setSchoolId(schoolId);
        st.setCoachId(coachId);
        st.setIdCardNo(protectedId.masked());
        st.setIdCardCipher(protectedId.cipher());
        st.setIdCardHash(protectedId.hash());
        st.setIdCardMasked(protectedId.masked());
        st.setEnrollDate(enrollDate);
        st.setLearningStage(learningStage);
        if (permitIssueDate != null) {
            st.setLearningPermitIssueDate(permitIssueDate);
            st.setLearningPermitExpireDate(permitIssueDate.plusYears(3));
        }
        st.setCreateTime(now);
        studentMapper.insert(st);
        return st;
    }

    private void evictAllCaches() {
        if (cacheManager == null) {
            return;
        }
        for (String name : cacheManager.getCacheNames()) {
            try {
                Cache cache = cacheManager.getCache(name);
                if (cache != null) {
                    cache.clear();
                }
            } catch (RuntimeException ex) {
                log.debug("sandbox_evict_cache_ignored cache={} err={}", name, ex.getMessage());
            }
        }
    }

    private void evictWebSocketSessions(List<String> identityKeys) {
        if (chatSessionEvictor == null || identityKeys == null || identityKeys.isEmpty()) {
            return;
        }
        for (String key : identityKeys) {
            try {
                chatSessionEvictor.evictIdentity(key, "沙箱环境已重置");
            } catch (RuntimeException ex) {
                log.debug("sandbox_evict_ws_ignored key={} err={}", key, ex.getMessage());
            }
        }
    }

    private record SeedCounts(
            int clearedTables,
            int preservedQuestionCount,
            int seededUsers,
            int seededSchools,
            int seededCoaches,
            int seededStudents,
            List<Long> schoolIds,
            List<Long> coachIds
    ) {
    }
}
