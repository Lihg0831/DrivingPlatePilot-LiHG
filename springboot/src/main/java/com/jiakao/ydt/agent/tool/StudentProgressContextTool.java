package com.jiakao.ydt.agent.tool;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizExamVenue;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.TreeSet;

/**
 * Reads the current student's exam registration, appointment, and recent training progress.
 * Resolves {@code studentId} strictly from {@code sys_student} by server-side {@code user_id}.
 */
@Component
public class StudentProgressContextTool implements DrivingAgentTool {

    public static final String NAME = "STUDENT_PROGRESS";
    private static final List<Integer> SUPPORTED_SUBJECTS = List.of(1, 4);
    private static final List<String> ACTIVE_APPOINTMENT_STATUSES = List.of("BOOKED", "CHECKED_IN");
    private static final int TRAINING_WINDOW_DAYS = 30;

    private final SysStudentMapper studentMapper;
    private final BizExamRegistrationMapper registrationMapper;
    private final BizExamVenueMapper venueMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final BizTrainingMapper trainingMapper;
    private final Clock clock;

    @Autowired
    public StudentProgressContextTool(SysStudentMapper studentMapper,
                                      BizExamRegistrationMapper registrationMapper,
                                      BizExamVenueMapper venueMapper,
                                      BizAppointmentMapper appointmentMapper,
                                      BizTrainingMapper trainingMapper) {
        this(studentMapper, registrationMapper, venueMapper, appointmentMapper, trainingMapper,
                Clock.systemDefaultZone());
    }

    public StudentProgressContextTool(SysStudentMapper studentMapper,
                                      BizExamRegistrationMapper registrationMapper,
                                      BizExamVenueMapper venueMapper,
                                      BizAppointmentMapper appointmentMapper,
                                      BizTrainingMapper trainingMapper,
                                      Clock clock) {
        this.studentMapper = studentMapper;
        this.registrationMapper = registrationMapper;
        this.venueMapper = venueMapper;
        this.appointmentMapper = appointmentMapper;
        this.trainingMapper = trainingMapper;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Result execute(DrivingAgentToolContext context) {
        if (context == null || context.user() == null
                || !Roles.STUDENT.equalsIgnoreCase(context.user().getRoleCode())) {
            throw new BusinessException(403, "STUDENT_PROGRESS Tool 仅学员可用");
        }
        Integer subject = requireSubject(context);
        Long userId = context.userId();

        SysStudent student = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, userId));
        if (student == null || student.getId() == null || !Objects.equals(student.getUserId(), userId)) {
            return Result.empty();
        }

        Long studentId = student.getId();
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate today = now.toLocalDate();

        List<BizExamRegistration> registrations = safeList(registrationMapper.selectList(
                new LambdaQueryWrapper<BizExamRegistration>()
                        .eq(BizExamRegistration::getStudentId, studentId)))
                .stream()
                .filter(Objects::nonNull)
                .filter(r -> Objects.equals(r.getStudentId(), studentId))
                .toList();

        BizExamRegistration upcoming = registrations.stream()
                .filter(r -> Objects.equals(normalizeExamSubject(r.getExamSubject()), subject))
                .filter(r -> r.getExamDate() != null && !r.getExamDate().isBefore(today))
                .filter(r -> isUpcomingStatus(normalizeStatus(r.getStatus())))
                .min(Comparator.comparingInt((BizExamRegistration r) ->
                                "APPROVED".equals(normalizeStatus(r.getStatus())) ? 0 : 1)
                        .thenComparing(BizExamRegistration::getExamDate)
                        .thenComparing(BizExamRegistration::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .orElse(null);

        LocalDate upcomingExamDate = upcoming == null ? null : upcoming.getExamDate();
        String upcomingExamStatus = upcoming == null ? "" : normalizeStatus(upcoming.getStatus());
        String upcomingExamVenueName = upcoming == null ? "" : resolveVenueName(upcoming.getVenueId());

        int pastRejectedRegistrationCount = (int) registrations.stream()
                .filter(r -> Objects.equals(normalizeExamSubject(r.getExamSubject()), subject))
                .filter(r -> "REJECTED".equals(normalizeStatus(r.getStatus())))
                .count();

        TreeSet<Integer> passedCodes = new TreeSet<>();
        for (BizExamRegistration reg : registrations) {
            if ("PASSED".equals(normalizeStatus(reg.getStatus()))) {
                Integer code = normalizeExamSubject(reg.getExamSubject());
                if (code != null) {
                    passedCodes.add(code);
                }
            }
        }
        List<String> passedSubjects = passedCodes.stream()
                .map(StudentProgressContextTool::subjectLabel)
                .toList();

        List<BizAppointment> appointments = safeList(appointmentMapper.selectList(
                new LambdaQueryWrapper<BizAppointment>()
                        .eq(BizAppointment::getStudentId, studentId)
                        .in(BizAppointment::getStatus, ACTIVE_APPOINTMENT_STATUSES)
                        .ge(BizAppointment::getAppointmentTime, now)))
                .stream()
                .filter(Objects::nonNull)
                .filter(a -> Objects.equals(a.getStudentId(), studentId))
                .filter(a -> ACTIVE_APPOINTMENT_STATUSES.contains(normalizeStatus(a.getStatus())))
                .filter(a -> a.getAppointmentTime() != null && !a.getAppointmentTime().isBefore(now))
                .toList();
        int upcomingAppointmentCount = appointments.size();
        LocalDateTime nextAppointmentAt = appointments.stream()
                .map(BizAppointment::getAppointmentTime)
                .min(Comparator.naturalOrder())
                .orElse(null);

        LocalDate trainingCutoff = today.minusDays(TRAINING_WINDOW_DAYS);
        List<BizTraining> trainings = safeList(trainingMapper.selectList(
                new LambdaQueryWrapper<BizTraining>()
                        .eq(BizTraining::getStudentId, studentId)
                        .ge(BizTraining::getTrainingDate, trainingCutoff)))
                .stream()
                .filter(Objects::nonNull)
                .filter(t -> Objects.equals(t.getStudentId(), studentId))
                .filter(t -> t.getTrainingDate() != null && !t.getTrainingDate().isBefore(trainingCutoff))
                .toList();
        int recentTrainingCount = trainings.size();
        BigDecimal totalHours = trainings.stream()
                .map(BizTraining::getDurationHours)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal recentTrainingHours = normalizeHours(totalHours);

        return new Result(
                upcomingExamDate,
                upcomingExamStatus,
                upcomingExamVenueName,
                pastRejectedRegistrationCount,
                passedSubjects,
                upcomingAppointmentCount,
                nextAppointmentAt,
                recentTrainingCount,
                recentTrainingHours);
    }

    private Integer requireSubject(DrivingAgentToolContext context) {
        Integer subject = context.request().subject();
        if (!SUPPORTED_SUBJECTS.contains(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
        return subject;
    }

    private String resolveVenueName(Long venueId) {
        if (venueId == null || venueMapper == null) {
            return "";
        }
        BizExamVenue venue = venueMapper.selectById(venueId);
        if (venue == null || venue.getName() == null) {
            return "";
        }
        return venue.getName().trim();
    }

    private static boolean isUpcomingStatus(String status) {
        return "APPROVED".equals(status) || "SUBMITTED".equals(status);
    }

    private static String normalizeStatus(String status) {
        return status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
    }

    private static Integer normalizeExamSubject(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "SUBJECT1", "科目一", "1" -> 1;
            case "SUBJECT2", "科目二", "2" -> 2;
            case "SUBJECT3", "科目三", "3" -> 3;
            case "SUBJECT4", "科目四", "4" -> 4;
            default -> null;
        };
    }

    private static String subjectLabel(int code) {
        return switch (code) {
            case 1 -> "科目一";
            case 2 -> "科目二";
            case 3 -> "科目三";
            case 4 -> "科目四";
            default -> "";
        };
    }

    private static BigDecimal normalizeHours(BigDecimal totalHours) {
        if (totalHours == null || totalHours.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal stripped = totalHours.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    private static <T> List<T> safeList(List<T> rows) {
        return rows == null ? List.of() : rows;
    }

    public record Result(
            LocalDate upcomingExamDate,
            String upcomingExamStatus,
            String upcomingExamVenueName,
            int pastRejectedRegistrationCount,
            List<String> passedSubjects,
            int upcomingAppointmentCount,
            LocalDateTime nextAppointmentAt,
            int recentTrainingCount,
            BigDecimal recentTrainingHours
    ) {
        public Result {
            upcomingExamStatus = upcomingExamStatus == null ? "" : upcomingExamStatus;
            upcomingExamVenueName = upcomingExamVenueName == null ? "" : upcomingExamVenueName;
            passedSubjects = List.copyOf(passedSubjects == null ? List.of() : passedSubjects);
            recentTrainingHours = recentTrainingHours == null ? BigDecimal.ZERO : recentTrainingHours;
        }

        public static Result empty() {
            return new Result(null, "", "", 0, List.of(), 0, null, 0, BigDecimal.ZERO);
        }
    }
}
