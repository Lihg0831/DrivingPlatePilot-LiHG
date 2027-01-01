package com.jiakao.ydt.billing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.billing.controller.TrainingAgreementController;
import com.jiakao.ydt.billing.controller.TrainingPackageController;
import com.jiakao.ydt.billing.dto.AgreementTemplateSaveRequest;
import com.jiakao.ydt.billing.dto.InstallmentPhaseConfig;
import com.jiakao.ydt.billing.dto.TrainingAgreementVO;
import com.jiakao.ydt.billing.dto.TrainingPackageSaveRequest;
import com.jiakao.ydt.billing.dto.TrainingPackageVO;
import com.jiakao.ydt.billing.entity.BizAgreementTemplate;
import com.jiakao.ydt.billing.entity.BizTrainingAgreement;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingAgreementMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.billing.service.TrainingAgreementService;
import com.jiakao.ydt.billing.service.TrainingPackageService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.storage.LocalDiskObjectStorageService;
import com.jiakao.ydt.storage.MediaStorageService;
import com.jiakao.ydt.storage.ObjectStorageService;
import com.jiakao.ydt.storage.StorageProperties;
import com.jiakao.ydt.storage.StoredObjectData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TrainingPackageAndAgreementTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @TempDir
    Path tempDir;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void packageServiceListsOnlyApprovedEnabledPublicPackagesAndValidatesInstallmentRounding() {
        BizTrainingPackageMapper pkgMapper = mock(BizTrainingPackageMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        BizAgreementTemplateMapper tplMapper = mock(BizAgreementTemplateMapper.class);
        ObjectMapper objectMapper = new ObjectMapper();

        TrainingPackageService service = new TrainingPackageService(pkgMapper, schoolMapper, tplMapper, objectMapper);

        SysSchool unapproved = new SysSchool();
        unapproved.setId(2L);
        unapproved.setStatus(1);
        unapproved.setAuditStatus("PENDING_REVIEW");
        when(schoolMapper.selectById(2L)).thenReturn(unapproved);
        assertThat(service.listPublic(2L, null)).isEmpty();

        SysSchool approved = new SysSchool();
        approved.setId(1L);
        approved.setName("阳光驾校");
        approved.setShortName("阳光");
        approved.setCity("杭州");
        approved.setStatus(1);
        approved.setAuditStatus("APPROVED");
        when(schoolMapper.selectById(1L)).thenReturn(approved);

        BizTrainingPackage pkg = new BizTrainingPackage();
        pkg.setId(10L);
        pkg.setSchoolId(1L);
        pkg.setPackageCode("C1_VIP");
        pkg.setName("C1 尊享分期班");
        pkg.setLicenseType("C1");
        pkg.setTrainingMode("VIP");
        pkg.setPrice(new BigDecimal("3999.00"));
        pkg.setAllowInstallment(1);
        pkg.setInstallmentPlanJson("[{\"phaseNo\":1,\"title\":\"定金\",\"ratio\":0.30,\"dueDays\":0},"
                + "{\"phaseNo\":2,\"title\":\"尾款\",\"ratio\":0.70,\"dueDays\":30}]");
        pkg.setFeaturesJson("[\"一对一教学\",\"包接送\"]");
        pkg.setStatus("ACTIVE");
        pkg.setDeleted(0);
        when(pkgMapper.selectList(any())).thenReturn(List.of(pkg));

        List<TrainingPackageVO> publicList = service.listPublic(1L, "c1");
        assertThat(publicList).hasSize(1);
        assertThat(publicList.get(0).getSchoolName()).isEqualTo("阳光驾校");
        assertThat(publicList.get(0).getInstallmentPlan()).hasSize(2);
        assertThat(publicList.get(0).getFeatures()).containsExactly("一对一教学", "包接送");

        // Rounding DOWN for 1..N-1 and last phase absorbs exact remainder
        List<InstallmentPhaseConfig> threePhases = List.of(
                new InstallmentPhaseConfig(1, "首期", new BigDecimal("0.3333"), 0),
                new InstallmentPhaseConfig(2, "中期", new BigDecimal("0.3333"), 15),
                new InstallmentPhaseConfig(3, "尾款", new BigDecimal("0.3334"), 30)
        );
        List<BigDecimal> amounts = service.computeInstallmentAmounts(new BigDecimal("100.00"), threePhases);
        assertThat(amounts).containsExactly(
                new BigDecimal("33.33"),
                new BigDecimal("33.33"),
                new BigDecimal("33.34"));
        assertThat(amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("100.00");
    }

    @Test
    void packageServiceRejectsInvalidPricesInstallmentsAndCrossSchoolWrites() {
        BizTrainingPackageMapper pkgMapper = mock(BizTrainingPackageMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        BizAgreementTemplateMapper tplMapper = mock(BizAgreementTemplateMapper.class);
        TrainingPackageService service = new TrainingPackageService(
                pkgMapper, schoolMapper, tplMapper, new ObjectMapper());

        SecurityUser schoolActor = new SecurityUser(10L, "school1", "", Roles.SCHOOL, 1L, true);
        SysSchool school1 = new SysSchool();
        school1.setId(1L);
        school1.setName("阳光驾校");
        school1.setStatus(1);
        when(schoolMapper.selectById(1L)).thenReturn(school1);

        // Cross-school create forbidden
        TrainingPackageSaveRequest crossSchoolReq = validInstallmentReq();
        crossSchoolReq.setSchoolId(2L);
        assertThatThrownBy(() -> service.createPackage(schoolActor, crossSchoolReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        // Zero / negative price rejected
        TrainingPackageSaveRequest zeroPriceReq = validInstallmentReq();
        zeroPriceReq.setPrice(BigDecimal.ZERO);
        assertThatThrownBy(() -> service.createPackage(schoolActor, zeroPriceReq))
                .isInstanceOf(BusinessException.class);

        TrainingPackageSaveRequest negOrigReq = validInstallmentReq();
        negOrigReq.setOriginalPrice(new BigDecimal("-10"));
        assertThatThrownBy(() -> service.createPackage(schoolActor, negOrigReq))
                .isInstanceOf(BusinessException.class);

        // < 2 phases rejected
        TrainingPackageSaveRequest onePhaseReq = validInstallmentReq();
        onePhaseReq.setInstallmentPlan(List.of(
                new InstallmentPhaseConfig(1, "全款", new BigDecimal("1.00"), 0)));
        assertThatThrownBy(() -> service.createPackage(schoolActor, onePhaseReq))
                .isInstanceOf(BusinessException.class);

        // Non-sequential phaseNo rejected
        TrainingPackageSaveRequest gapPhaseReq = validInstallmentReq();
        gapPhaseReq.setInstallmentPlan(List.of(
                new InstallmentPhaseConfig(1, "首期", new BigDecimal("0.40"), 0),
                new InstallmentPhaseConfig(3, "尾款", new BigDecimal("0.60"), 30)));
        assertThatThrownBy(() -> service.createPackage(schoolActor, gapPhaseReq))
                .isInstanceOf(BusinessException.class);

        // Sum != 1.00 rejected
        TrainingPackageSaveRequest badSumReq = validInstallmentReq();
        badSumReq.setInstallmentPlan(List.of(
                new InstallmentPhaseConfig(1, "首期", new BigDecimal("0.40"), 0),
                new InstallmentPhaseConfig(2, "尾款", new BigDecimal("0.55"), 30)));
        assertThatThrownBy(() -> service.createPackage(schoolActor, badSumReq))
                .isInstanceOf(BusinessException.class);

        // Decreasing dueDays rejected
        TrainingPackageSaveRequest badDueDaysReq = validInstallmentReq();
        badDueDaysReq.setInstallmentPlan(List.of(
                new InstallmentPhaseConfig(1, "首期", new BigDecimal("0.40"), 30),
                new InstallmentPhaseConfig(2, "尾款", new BigDecimal("0.60"), 10)));
        assertThatThrownBy(() -> service.createPackage(schoolActor, badDueDaysReq))
                .isInstanceOf(BusinessException.class);

        // Valid create succeeds
        TrainingPackageSaveRequest okReq = validInstallmentReq();
        when(pkgMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            BizTrainingPackage p = inv.getArgument(0);
            p.setId(99L);
            return 1;
        }).when(pkgMapper).insert(any(BizTrainingPackage.class));

        TrainingPackageVO created = service.createPackage(schoolActor, okReq);
        assertThat(created.getId()).isEqualTo(99L);
        assertThat(created.getSchoolId()).isEqualTo(1L);
        assertThat(created.getInstallmentPlan()).hasSize(2);
    }

    @Test
    void agreementServiceSanitizesXssEscapesPartiesMasksIdCardAndArchivesToObjectStorage() {
        BizAgreementTemplateMapper tplMapper = mock(BizAgreementTemplateMapper.class);
        BizTrainingAgreementMapper agrMapper = mock(BizTrainingAgreementMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysMediaFileMapper mediaMapper = mock(SysMediaFileMapper.class);
        LocalDiskObjectStorageService storage = new LocalDiskObjectStorageService(tempDir.toString());
        StorageProperties storageProps = new StorageProperties();
        Clock clock = Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), SHANGHAI);

        TrainingAgreementService service = new TrainingAgreementService(
                tplMapper, agrMapper, schoolMapper, mediaMapper,
                storage, storageProps, PiiCryptoService.noKeyFallback(), new ObjectMapper(), clock);

        // Template save strips <script>, <iframe>, <object>, <embed>, on*=, javascript:, data:text/html
        SecurityUser schoolActor = new SecurityUser(10L, "school1", "", Roles.SCHOOL, 1L, true);
        AgreementTemplateSaveRequest tplReq = new AgreementTemplateSaveRequest();
        tplReq.setTitle("标准驾驶协议");
        tplReq.setVersion("v2.0");
        tplReq.setIsDefault(1);
        tplReq.setContentHtml("""
                <div>甲方：{{schoolName}}，乙方：{{studentName}}（{{studentIdCardMasked}}）</div>
                <script>alert('xss')</script>
                <iframe src="https://evil.test"></iframe>
                <object data="evil.swf"></object>
                <embed src="evil.swf">
                <svg/onload=alert(1)>
                <math><mtext>x</mtext></math>
                <img src="x" onerror="alert(2)">
                <img/src=x/onerror=alert(4)>
                <a href="javascript:alert(3)">bad</a>
                <a href="&#106;avascript:alert(5)">badEntity</a>
                <a href="data:text/html,<b>hi</b>">bad2</a>
                """);
        doAnswer(inv -> {
            BizAgreementTemplate t = inv.getArgument(0);
            t.setId(55L);
            return 1;
        }).when(tplMapper).insert(any(BizAgreementTemplate.class));

        BizAgreementTemplate savedTpl = service.createTemplate(schoolActor, tplReq);
        assertThat(savedTpl.getContentHtml())
                .contains("{{schoolName}}")
                .doesNotContain("<script")
                .doesNotContain("<iframe")
                .doesNotContain("<object")
                .doesNotContain("<embed")
                .doesNotContain("<svg")
                .doesNotContain("<math")
                .doesNotContain("onload")
                .doesNotContain("onerror")
                .doesNotContain("javascript:")
                .doesNotContain("&#106;avascript:")
                .doesNotContain("data:text/html");
        verify(tplMapper).clearDefaultForSchool(1L, 55L);

        // Sign & archive with maliciously crafted student/school names + raw ID card
        when(tplMapper.selectById(55L)).thenReturn(savedTpl);

        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setName("阳光<script>alert(9)</script>驾校");
        school.setShortName("阳光");
        school.setLicenseNo("HZ-001");
        school.setAddress("杭州市西湖区");
        school.setContactPhone("0571-88889999");

        BizTrainingPackage pkg = new BizTrainingPackage();
        pkg.setId(10L);
        pkg.setSchoolId(1L);
        pkg.setPackageCode("C1_STD");
        pkg.setName("C1 标准班");
        pkg.setLicenseType("C1");
        pkg.setTrainingMode("STANDARD");
        pkg.setAgreementTemplateId(55L);

        BizTuitionOrder order = new BizTuitionOrder();
        order.setId(200L);
        order.setOrderNo("ORD202612300001");
        order.setSchoolId(1L);
        order.setStudentUserId(88L);
        order.setApplicantName("<img src=x onerror=alert(1)>张三");
        order.setPhone("13800138000");
        order.setPaymentMode("FULL");
        order.setTotalAmount(new BigDecimal("3680.00"));

        SysStudent student = new SysStudent();
        student.setId(77L);
        student.setUserId(88L);
        student.setIdCardNo("330106199901011234");
        student.setIdCardMasked(null);

        BizTuitionBill bill = new BizTuitionBill();
        bill.setPhaseNo(1);
        bill.setPhaseTitle("全款学费");
        bill.setAmount(new BigDecimal("3680.00"));
        bill.setDueDate(LocalDate.of(2026, 12, 30));

        doAnswer(inv -> {
            BizTrainingAgreement a = inv.getArgument(0);
            a.setId(300L);
            return 1;
        }).when(agrMapper).insert(any(BizTrainingAgreement.class));
        doAnswer(inv -> {
            SysMediaFile mf = inv.getArgument(0);
            mf.setId(400L);
            return 1;
        }).when(mediaMapper).insert(any(SysMediaFile.class));

        BizTrainingAgreement agreement = service.signAndArchiveAgreement(
                order, school, pkg, student, null, List.of(bill), "192.0.2.10");

        assertThat(agreement.getId()).isEqualTo(300L);
        assertThat(agreement.getArchiveFileId()).isEqualTo(400L);
        assertThat(agreement.getContentSha256()).hasSize(64);
        // Raw ID card NEVER enters snapshot or rendered HTML; only masked form is present
        assertThat(agreement.getPartyBSnapshotJson())
                .contains("3301**********1234")
                .doesNotContain("330106199901011234");
        assertThat(agreement.getContentHtml())
                .contains("3301**********1234")
                .doesNotContain("330106199901011234")
                .contains("&lt;script&gt;")
                .contains("&lt;img src=x onerror=alert(1)&gt;")
                .doesNotContain("<script>");

        ArgumentCaptor<SysMediaFile> mfCaptor = ArgumentCaptor.forClass(SysMediaFile.class);
        verify(mediaMapper).insert(mfCaptor.capture());
        SysMediaFile archived = mfCaptor.getValue();
        assertThat(archived.getObjectKey()).startsWith("agreements/2026/12/30/").endsWith(".html");
        assertThat(archived.getBizScope()).isEqualTo(MediaStorageService.SCOPE_AGREEMENT_DOC);
        assertThat(archived.getVisibility()).isEqualTo("PRIVATE");
        assertThat(archived.getBindStatus()).isEqualTo(MediaStorageService.BIND_BOUND);
        assertThat(archived.getOwnerRefType()).isEqualTo("TRAINING_AGREEMENT");
        assertThat(archived.getOwnerRefId()).isEqualTo(300L);

        StoredObjectData storedData = storage.getObject(archived.getObjectKey());
        assertThat(storedData).isNotNull();
        assertThat(new String(storedData.content(), StandardCharsets.UTF_8)).isEqualTo(agreement.getContentHtml());

        // Access control on view & archive download
        when(agrMapper.selectById(300L)).thenReturn(agreement);
        when(schoolMapper.selectById(1L)).thenReturn(school);
        when(mediaMapper.selectById(400L)).thenReturn(archived);

        SecurityUser ownerStudent = new SecurityUser(88L, "stu88", "", Roles.STUDENT, null, true);
        SecurityUser otherStudent = new SecurityUser(89L, "stu89", "", Roles.STUDENT, null, true);
        TrainingAgreementVO vo = service.getAgreement(ownerStudent, 300L);
        assertThat(vo.getAgreementNo()).isEqualTo(agreement.getAgreementNo());
        assertThatThrownBy(() -> service.getAgreement(otherStudent, 300L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        TrainingAgreementService.ArchiveDownload dl = service.downloadArchive(ownerStudent, 300L);
        assertThat(new String(dl.content(), StandardCharsets.UTF_8)).isEqualTo(agreement.getContentHtml());
    }

    @Test
    void agreementServiceFallsBackToBuiltinTemplateAndDegradesCleanlyWhenStorageFails() throws Exception {
        BizAgreementTemplateMapper tplMapper = mock(BizAgreementTemplateMapper.class);
        BizTrainingAgreementMapper agrMapper = mock(BizTrainingAgreementMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysMediaFileMapper mediaMapper = mock(SysMediaFileMapper.class);
        ObjectStorageService failingStorage = mock(ObjectStorageService.class);
        when(failingStorage.providerName()).thenReturn(ObjectStorageService.PROVIDER_LOCAL);
        doThrow(new RuntimeException("disk full")).when(failingStorage).putObject(anyString(), any(), anyString());

        TrainingAgreementService service = new TrainingAgreementService(
                tplMapper, agrMapper, schoolMapper, mediaMapper,
                failingStorage, new StorageProperties(), PiiCryptoService.noKeyFallback(),
                new ObjectMapper(), Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), SHANGHAI));

        when(tplMapper.selectOne(any())).thenReturn(null);
        doAnswer(inv -> {
            BizTrainingAgreement a = inv.getArgument(0);
            a.setId(301L);
            return 1;
        }).when(agrMapper).insert(any(BizTrainingAgreement.class));

        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setName("远航驾校");
        BizTrainingPackage pkg = new BizTrainingPackage();
        pkg.setId(11L);
        pkg.setSchoolId(1L);
        pkg.setPackageCode("C2_STD");
        pkg.setName("C2 舒适班");
        pkg.setLicenseType("C2");
        pkg.setTrainingMode("STANDARD");

        BizTuitionOrder order = new BizTuitionOrder();
        order.setId(201L);
        order.setOrderNo("ORD202612300002");
        order.setSchoolId(1L);
        order.setStudentUserId(88L);
        order.setApplicantName("李四");
        order.setPhone("13900139000");
        order.setPaymentMode("FULL");
        order.setTotalAmount(new BigDecimal("4200.00"));

        BizTrainingAgreement agreement = service.signAndArchiveAgreement(
                order, school, pkg, null, "330106199801019999", List.of(), "127.0.0.1");
        assertThat(agreement.getTemplateId()).isEqualTo(0L);
        assertThat(agreement.getTemplateVersion()).isEqualTo("v1.0-platform");
        assertThat(agreement.getArchiveFileId()).isNull();
        assertThat(agreement.getContentHtml()).contains("远航驾校").contains("3301**********9999");

        when(agrMapper.selectById(301L)).thenReturn(agreement);
        SecurityUser ownerStudent = new SecurityUser(88L, "stu88", "", Roles.STUDENT, null, true);
        TrainingAgreementService.ArchiveDownload dl = service.downloadArchive(ownerStudent, 301L);
        assertThat(new String(dl.content(), StandardCharsets.UTF_8)).isEqualTo(agreement.getContentHtml());

        // Controller download headers + rate-limit + @AuditLog contract
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(ownerStudent, null, ownerStudent.getAuthorities()));
        TrainingAgreementController agrController = new TrainingAgreementController(service);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(agrController).build();
        mvc.perform(get("/agreements/301/archive"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/html;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"agreement-" + agreement.getAgreementNo() + ".html\""))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        PublicRateLimitGuard rateLimitGuard = mock(PublicRateLimitGuard.class);
        TrainingPackageService pkgService = mock(TrainingPackageService.class);
        when(pkgService.listPublic(null, null)).thenReturn(List.of());
        TrainingPackageController pkgController = new TrainingPackageController(pkgService, rateLimitGuard);
        MockMvc pkgMvc = MockMvcBuilders.standaloneSetup(pkgController).build();
        pkgMvc.perform(get("/packages/public")).andExpect(status().isOk());
        verify(rateLimitGuard).checkPublicPackages(any());

        assertAuditModuleBilling(TrainingPackageController.class.getMethod("create", TrainingPackageSaveRequest.class));
        assertAuditModuleBilling(TrainingPackageController.class.getMethod("update", Long.class, TrainingPackageSaveRequest.class));
        assertAuditModuleBilling(TrainingPackageController.class.getMethod("updateStatus", Long.class, String.class, java.util.Map.class));
        assertAuditModuleBilling(TrainingPackageController.class.getMethod("delete", Long.class));
        assertAuditModuleBilling(TrainingAgreementController.class.getMethod("createTemplate", AgreementTemplateSaveRequest.class));
        assertAuditModuleBilling(TrainingAgreementController.class.getMethod("updateTemplate", Long.class, AgreementTemplateSaveRequest.class));
    }

    private static void assertAuditModuleBilling(Method method) {
        AuditLog audit = method.getAnnotation(AuditLog.class);
        assertThat(audit).as("Method %s must carry @AuditLog", method.getName()).isNotNull();
        assertThat(audit.module()).isEqualTo("BILLING");
    }

    private static TrainingPackageSaveRequest validInstallmentReq() {
        TrainingPackageSaveRequest req = new TrainingPackageSaveRequest();
        req.setPackageCode("C1_INS");
        req.setName("C1 分期畅学班");
        req.setLicenseType("C1");
        req.setTrainingMode("STANDARD");
        req.setPrice(new BigDecimal("3600.00"));
        req.setOriginalPrice(new BigDecimal("4000.00"));
        req.setAllowInstallment(1);
        req.setInstallmentPlan(List.of(
                new InstallmentPhaseConfig(1, "首期定金", new BigDecimal("0.30"), 0),
                new InstallmentPhaseConfig(2, "尾款", new BigDecimal("0.70"), 30)
        ));
        req.setFeatures(List.of("含科目二三模拟", "免费补考"));
        return req;
    }
}
