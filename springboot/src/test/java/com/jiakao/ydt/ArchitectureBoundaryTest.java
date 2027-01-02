package com.jiakao.ydt;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.dependencies.SliceAssignment;
import com.tngtech.archunit.library.dependencies.SliceIdentifier;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * OPT-02 架构边界守护：
 * 1. 禁止新增或垂直域 Controller 直接注入 Mapper（冻结既有的 15 个水平遗留 Controller 基线，防退化）；
 * 2. 禁止 Domain / Service 逆向依赖 Controller（冻结既有的 5 个遗留 CommandService DTO 引用基线）；
 * 3. 禁止新领域包（sms/ocr/insurance/compliance）及无环域（evalarena/finops/studyplus/extnotify/billing）之间循环依赖。
 */
@AnalyzeClasses(packages = "com.jiakao.ydt", importOptions = ImportOption.DoNotIncludeTests.class)
public class ArchitectureBoundaryTest {

    /**
     * 历史遗留：com.jiakao.ydt.controller 中既有的 15 个直接注入 Mapper 的控制器。
     * 只允许随渐进迁移减少，严禁新增（详见 docs/adr/0004-domain-package-evolution-guide.md）。
     */
    private static final Set<String> LEGACY_MAPPER_CONTROLLERS = Set.of(
            "com.jiakao.ydt.controller.AppointmentController",
            "com.jiakao.ydt.controller.AuditLogController",
            "com.jiakao.ydt.controller.CoachController",
            "com.jiakao.ydt.controller.EnrollmentController",
            "com.jiakao.ydt.controller.ExamRegistrationController",
            "com.jiakao.ydt.controller.ExamVenueController",
            "com.jiakao.ydt.controller.QuestionController",
            "com.jiakao.ydt.controller.ReportController",
            "com.jiakao.ydt.controller.SchoolController",
            "com.jiakao.ydt.controller.SchoolExamPolicyController",
            "com.jiakao.ydt.controller.StudentController",
            "com.jiakao.ydt.controller.StudentRosterController",
            "com.jiakao.ydt.controller.TrainingController",
            "com.jiakao.ydt.controller.UserController",
            "com.jiakao.ydt.controller.WrongBookController");

    /**
     * 历史遗留：引用了 Controller 内部静态请求体类的 5 个 CommandService。
     * 只允许随重构拆出独立 DTO 后减少，严禁新增。
     */
    private static final Set<String> LEGACY_CONTROLLER_DTO_SERVICES = Set.of(
            "com.jiakao.ydt.service.AppointmentCommandService",
            "com.jiakao.ydt.service.ExamRegistrationCommandService",
            "com.jiakao.ydt.service.SchoolCommandService",
            "com.jiakao.ydt.service.TrainingCommandService",
            "com.jiakao.ydt.service.UserCommandService");

    /**
     * 必须保持零循环依赖的新领域包与无环垂直域包（显式排除存在历史双向引用的 chat/storage）。
     */
    private static final Set<String> ACYCLIC_DOMAIN_PACKAGES = Set.of(
            "sms",
            "ocr",
            "insurance",
            "compliance",
            "evalarena",
            "finops",
            "studyplus",
            "extnotify",
            "billing");

    private static DescribedPredicate<JavaClass> controllerClassesNotInLegacyBaseline() {
        return new DescribedPredicate<>("controllers outside the 15-class legacy horizontal baseline") {
            @Override
            public boolean test(JavaClass javaClass) {
                boolean isController = javaClass.isAnnotatedWith(RestController.class)
                        || javaClass.isAnnotatedWith(Controller.class)
                        || javaClass.getPackageName().contains(".controller");
                return isController && !LEGACY_MAPPER_CONTROLLERS.contains(javaClass.getName());
            }
        };
    }

    private static DescribedPredicate<JavaClass> nonLegacyControllerReferenceClasses() {
        return new DescribedPredicate<>("non-controller classes outside the 5-class legacy CommandService baseline") {
            @Override
            public boolean test(JavaClass javaClass) {
                return !LEGACY_CONTROLLER_DTO_SERVICES.contains(javaClass.getName());
            }
        };
    }

    @ArchTest
    static final ArchRule controllersMustNotDependOnMappers =
            noClasses()
                    .that(controllerClassesNotInLegacyBaseline())
                    .should().dependOnClassesThat().resideInAPackage("..mapper..")
                    .because("Controllers must delegate persistence and transaction boundaries to service layer (ADR-0004)");

    @ArchTest
    static final ArchRule servicesAndDomainMustNotReverseDependOnControllers =
            noClasses()
                    .that().resideOutsideOfPackage("..controller..")
                    .and(nonLegacyControllerReferenceClasses())
                    .should().dependOnClassesThat().resideInAPackage("..controller..")
                    .because("Domain/service/dto layers must not reverse-depend on controller classes (ADR-0004)");

    @ArchTest
    static final ArchRule newAndAcyclicDomainPackagesMustBeFreeOfCycles =
            SlicesRuleDefinition.slices()
                    .assignedFrom(new SliceAssignment() {
                        @Override
                        public SliceIdentifier getIdentifierOf(JavaClass javaClass) {
                            String pkg = javaClass.getPackageName();
                            String prefix = "com.jiakao.ydt.";
                            if (!pkg.startsWith(prefix)) {
                                return SliceIdentifier.ignore();
                            }
                            String rest = pkg.substring(prefix.length());
                            int dot = rest.indexOf('.');
                            String domain = dot < 0 ? rest : rest.substring(0, dot);
                            return ACYCLIC_DOMAIN_PACKAGES.contains(domain)
                                    ? SliceIdentifier.of(domain)
                                    : SliceIdentifier.ignore();
                        }

                        @Override
                        public String getDescription() {
                            return "acyclic domain packages (sms, ocr, insurance, compliance, evalarena, finops, studyplus, extnotify, billing)";
                        }
                    })
                    .should().beFreeOfCycles()
                    .allowEmptyShould(true)
                    .because("New and vertical domain packages must remain acyclic; decouple cross-domain flows via Spring events or SPI (ADR-0004)");
}
