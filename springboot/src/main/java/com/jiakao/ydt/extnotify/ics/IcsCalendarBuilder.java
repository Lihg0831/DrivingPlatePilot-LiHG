package com.jiakao.ydt.extnotify.ics;

import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * RFC 5545 标准 `.ics` 日历构建器（CRLF 行尾、防 CRLF 注入转义、UTF-8 75 字节安全折行与 VALARM 提醒）。
 */
@Component
public class IcsCalendarBuilder {

    public static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter LOCAL_ICS_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");
    private static final DateTimeFormatter UTC_ICS_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    private static final String CRLF = "\r\n";
    private static final int MAX_LINE_OCTETS = 75;

    private final Clock clock;

    public IcsCalendarBuilder() {
        this(Clock.systemUTC());
    }

    public IcsCalendarBuilder(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public byte[] buildAppointmentIcs(
            BizAppointment appt,
            @Nullable String schoolName,
            @Nullable String schoolAddress) {
        Objects.requireNonNull(appt, "appt must not be null");
        if (appt.getId() == null || appt.getAppointmentTime() == null) {
            throw new IllegalArgumentException("预约编号与预约时间不能为空");
        }
        LocalDateTime start = appt.getAppointmentTime();
        int duration = (appt.getDurationMinutes() != null && appt.getDurationMinutes() > 0)
                ? appt.getDurationMinutes()
                : 120;
        LocalDateTime end = (appt.getAppointmentEndTime() != null && appt.getAppointmentEndTime().isAfter(start))
                ? appt.getAppointmentEndTime()
                : start.plusMinutes(duration);

        String subjectLabel = resolveAppointmentSubjectLabel(appt.getSubjectType());
        StringBuilder summary = new StringBuilder("【驾考直通车】").append(subjectLabel);
        if (hasText(appt.getCoachNickname())) {
            summary.append(" - ").append(appt.getCoachNickname().trim()).append("教练");
        }

        StringBuilder desc = new StringBuilder();
        desc.append("训练科目：").append(subjectLabel);
        if (hasText(appt.getCoachNickname())) {
            desc.append("\n带教教练：").append(appt.getCoachNickname().trim());
        }
        if (hasText(appt.getStudentNickname())) {
            desc.append("\n预约学员：").append(appt.getStudentNickname().trim());
        }
        if (hasText(appt.getVehiclePlateNo())) {
            desc.append("\n教练车辆：").append(appt.getVehiclePlateNo().trim());
        }
        if (hasText(schoolName)) {
            desc.append("\n所属驾校：").append(schoolName.trim());
        }
        if (hasText(appt.getRemark())) {
            desc.append("\n预约备注：").append(appt.getRemark().trim());
        }

        String location = joinLocation(schoolName, schoolAddress);

        return renderCalendar(
                "ydt-appt-" + appt.getId() + "@jiakao-ydt",
                start,
                end,
                summary.toString(),
                desc.toString(),
                location,
                "-PT2H",
                "练车预约提醒：您的" + subjectLabel + "将在 2 小时后开始");
    }

    public byte[] buildExamRegistrationIcs(BizExamRegistration reg) {
        Objects.requireNonNull(reg, "reg must not be null");
        if (reg.getId() == null || reg.getExamDate() == null) {
            throw new IllegalArgumentException("报考编号与考试日期不能为空");
        }
        LocalDate examDate = reg.getExamDate();
        LocalDateTime start = examDate.atTime(9, 0);
        LocalDateTime end = examDate.atTime(10, 30);

        String subjectLabel = resolveExamSubjectLabel(reg.getExamSubject());
        StringBuilder summary = new StringBuilder("【驾考直通车】").append(subjectLabel);
        if (hasText(reg.getVenueName())) {
            summary.append(" - ").append(reg.getVenueName().trim());
        }

        StringBuilder desc = new StringBuilder();
        desc.append("考试科目：").append(subjectLabel);
        if (hasText(reg.getStudentNickname())) {
            desc.append("\n参考学员：").append(reg.getStudentNickname().trim());
        }
        if (hasText(reg.getVenueName())) {
            desc.append("\n考场名称：").append(reg.getVenueName().trim());
        }
        if (hasText(reg.getOfficialReceiptNo())) {
            desc.append("\n12123 受理号：").append(reg.getOfficialReceiptNo().trim());
        }
        if (hasText(reg.getRemark())) {
            desc.append("\n报考备注：").append(reg.getRemark().trim());
        }
        desc.append("\n提示：请携带本人有效身份证件提前 30 分钟抵达考场候考。");

        return renderCalendar(
                "ydt-exam-" + reg.getId() + "@jiakao-ydt",
                start,
                end,
                summary.toString(),
                desc.toString(),
                hasText(reg.getVenueName()) ? reg.getVenueName().trim() : null,
                "-PT24H",
                "考试提醒：您的" + subjectLabel + "将在 24 小时后进行，请准备好证件");
    }

    private byte[] renderCalendar(
            String uid,
            LocalDateTime start,
            LocalDateTime end,
            String summary,
            String description,
            @Nullable String location,
            String alarmTrigger,
            String alarmDescription) {
        String dtStamp = ZonedDateTime.now(clock).withZoneSameInstant(ZoneOffset.UTC).format(UTC_ICS_FMT);

        StringBuilder sb = new StringBuilder(1024);
        appendLine(sb, "BEGIN:VCALENDAR");
        appendLine(sb, "VERSION:2.0");
        appendLine(sb, "PRODID:-//Jiakao Yidiantong//DrivingTest SaaS//ZH");
        appendLine(sb, "CALSCALE:GREGORIAN");
        appendLine(sb, "METHOD:PUBLISH");
        appendLine(sb, "X-WR-TIMEZONE:Asia/Shanghai");

        // 标准 Asia/Shanghai 时区定义
        appendLine(sb, "BEGIN:VTIMEZONE");
        appendLine(sb, "TZID:Asia/Shanghai");
        appendLine(sb, "BEGIN:STANDARD");
        appendLine(sb, "TZOFFSETFROM:+0800");
        appendLine(sb, "TZOFFSETTO:+0800");
        appendLine(sb, "TZNAME:CST");
        appendLine(sb, "DTSTART:19700101T000000");
        appendLine(sb, "END:STANDARD");
        appendLine(sb, "END:VTIMEZONE");

        appendLine(sb, "BEGIN:VEVENT");
        appendLine(sb, "UID:" + escapeText(uid));
        appendLine(sb, "DTSTAMP:" + dtStamp);
        appendLine(sb, "DTSTART;TZID=Asia/Shanghai:" + start.format(LOCAL_ICS_FMT));
        appendLine(sb, "DTEND;TZID=Asia/Shanghai:" + end.format(LOCAL_ICS_FMT));
        appendLine(sb, "STATUS:CONFIRMED");
        appendLine(sb, "SUMMARY:" + escapeText(summary));
        appendLine(sb, "DESCRIPTION:" + escapeText(description));
        if (hasText(location)) {
            appendLine(sb, "LOCATION:" + escapeText(location));
        }

        appendLine(sb, "BEGIN:VALARM");
        appendLine(sb, "ACTION:DISPLAY");
        appendLine(sb, "TRIGGER:" + alarmTrigger);
        appendLine(sb, "DESCRIPTION:" + escapeText(alarmDescription));
        appendLine(sb, "END:VALARM");

        appendLine(sb, "END:VEVENT");
        appendLine(sb, "END:VCALENDAR");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * RFC 5545 文本清洗与转义：先剥离 {@code \r\n}、孤立 {@code \r} 及危险控制字符以彻底阻断 CRLF 属性注入，
     * 再按规范转义 {@code \}、{@code ;}、{@code ,} 与 {@code \n}。
     */
    public static String escapeText(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String stripped = raw.replace("\r\n", " ").replace("\r", "");
        StringBuilder clean = new StringBuilder(stripped.length());
        for (int i = 0; i < stripped.length(); i++) {
            char ch = stripped.charAt(i);
            if (ch == '\n') {
                clean.append(ch);
            } else if (Character.isISOControl(ch)) {
                // 跳过其他不可见控制字符
            } else {
                clean.append(ch);
            }
        }
        String s = clean.toString();
        StringBuilder escaped = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '\\' -> escaped.append("\\\\");
                case ';' -> escaped.append("\\;");
                case ',' -> escaped.append("\\,");
                case '\n' -> escaped.append("\\n");
                default -> escaped.append(ch);
            }
        }
        return escaped.toString();
    }

    /**
     * RFC 5545 §3.1 75-octet（UTF-8 字节）安全折行，不拆分多字节 UTF-8 字符及代理对。
     */
    public static String foldLine(String line) {
        if (line == null || line.isEmpty()) {
            return "";
        }
        byte[] allBytes = line.getBytes(StandardCharsets.UTF_8);
        if (allBytes.length <= MAX_LINE_OCTETS) {
            return line;
        }
        StringBuilder out = new StringBuilder(line.length() + 16);
        int currentOctets = 0;
        int i = 0;
        while (i < line.length()) {
            int cp = line.codePointAt(i);
            int charCount = Character.charCount(cp);
            String cpStr = line.substring(i, i + charCount);
            int cpBytes = cpStr.getBytes(StandardCharsets.UTF_8).length;
            if (currentOctets + cpBytes > MAX_LINE_OCTETS) {
                out.append(CRLF).append(' ');
                currentOctets = 1; // 续行前导空格占 1 octet
            }
            out.append(cpStr);
            currentOctets += cpBytes;
            i += charCount;
        }
        return out.toString();
    }

    private static void appendLine(StringBuilder sb, String line) {
        sb.append(foldLine(line)).append(CRLF);
    }

    private static String resolveAppointmentSubjectLabel(@Nullable String subjectType) {
        if (subjectType == null) {
            return "驾校练车预约";
        }
        return switch (subjectType.trim().toUpperCase()) {
            case "SUBJECT2" -> "科目二练车预约";
            case "SUBJECT3" -> "科目三练车预约";
            default -> "驾校练车预约";
        };
    }

    private static String resolveExamSubjectLabel(@Nullable String examSubject) {
        if (examSubject == null) {
            return "驾考考试";
        }
        return switch (examSubject.trim().toUpperCase()) {
            case "SUBJECT1" -> "科目一理论考试";
            case "SUBJECT2" -> "科目二场地考试";
            case "SUBJECT3" -> "科目三路考";
            case "SUBJECT4" -> "科目四安全文明考试";
            default -> "驾考考试";
        };
    }

    @Nullable
    private static String joinLocation(@Nullable String schoolName, @Nullable String schoolAddress) {
        boolean hasName = hasText(schoolName);
        boolean hasAddr = hasText(schoolAddress);
        if (hasName && hasAddr) {
            return schoolName.trim() + "（" + schoolAddress.trim() + "）";
        }
        if (hasName) {
            return schoolName.trim();
        }
        if (hasAddr) {
            return schoolAddress.trim();
        }
        return null;
    }

    private static boolean hasText(@Nullable String s) {
        return s != null && !s.isBlank();
    }
}
