package com.jiakao.ydt.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 教练端 Agent v2 与实时监测引擎共用的只读全景取证 Mapper（严格绑定 schoolId + coachId）。
 */
@Mapper
public interface CoachStudentDetailMapper {

    record StudentBaseRow(
            Long studentId,
            Long userId,
            String displayName,
            Integer learningStage,
            LocalDate enrollDate,
            LocalDateTime createTime) {
    }

    record MockSubjectRow(
            Long studentId,
            Integer subject,
            Integer attempts,
            BigDecimal averageScore,
            Integer latestScore,
            BigDecimal passRate,
            LocalDateTime lastMockAt) {
    }

    record WrongSubjectRow(
            Long studentId,
            Integer subject,
            Integer wrongCount,
            Integer stubbornCount) {
    }

    record RealExamRow(
            Long id,
            Long studentId,
            String examSubject,
            String status,
            Integer examScore,
            LocalDate examDate) {
    }

    record TrainingRow(
            Long studentId,
            String subjectType,
            LocalDate trainingDate,
            BigDecimal durationHours,
            Integer score) {
    }

    record ActivityRow(
            Long studentId,
            LocalDate lastTrainingDate,
            LocalDateTime lastAppointmentAt,
            LocalDateTime lastMockAt,
            Integer upcomingAppointmentCount) {
    }

    @Select("""
            <script>
            SELECT s.id AS studentId,
                   s.user_id AS userId,
                   COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
                   COALESCE(s.learning_stage, 1) AS learningStage,
                   s.enroll_date AS enrollDate,
                   s.create_time AS createTime
              FROM sys_student s
              JOIN sys_user u ON u.id = s.user_id
             WHERE s.school_id = #{schoolId}
               AND s.coach_id = #{coachId}
               <if test="studentId != null">
                 AND s.id = #{studentId}
               </if>
          ORDER BY s.id ASC
             LIMIT 100
            </script>
            """)
    List<StudentBaseRow> selectStudents(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId,
            @Param("studentId") Long studentId);

    @Select("""
            <script>
            SELECT s.id AS studentId,
                   m.subject AS subject,
                   COUNT(m.id) AS attempts,
                   ROUND(AVG(m.score), 1) AS averageScore,
                   (SELECT m2.score
                      FROM biz_mock_exam m2
                     WHERE m2.user_id = s.user_id
                       AND m2.subject = m.subject
                       AND m2.create_time &gt;= #{from}
                       AND m2.create_time &lt;= #{cutoff}
                  ORDER BY m2.create_time DESC, m2.id DESC
                     LIMIT 1) AS latestScore,
                   ROUND(AVG(CASE WHEN m.score &gt;= 90 THEN 100.0 ELSE 0.0 END), 1) AS passRate,
                   MAX(m.create_time) AS lastMockAt
              FROM sys_student s
              JOIN biz_mock_exam m ON m.user_id = s.user_id
             WHERE s.school_id = #{schoolId}
               AND s.coach_id = #{coachId}
               AND m.subject IN (1, 4)
               AND m.create_time &gt;= #{from}
               AND m.create_time &lt;= #{cutoff}
               <if test="studentId != null">
                 AND s.id = #{studentId}
               </if>
          GROUP BY s.id, s.user_id, m.subject
          ORDER BY s.id ASC, m.subject ASC
             LIMIT 200
            </script>
            """)
    List<MockSubjectRow> selectMockStatsBySubject(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId,
            @Param("studentId") Long studentId,
            @Param("from") LocalDateTime from,
            @Param("cutoff") LocalDateTime cutoff);

    @Select("""
            <script>
            SELECT s.id AS studentId,
                   q.subject AS subject,
                   COUNT(wb.id) AS wrongCount,
                   SUM(CASE WHEN wb.wrong_count &gt;= 2 THEN 1 ELSE 0 END) AS stubbornCount
              FROM sys_student s
              JOIN biz_wrong_book wb ON wb.user_id = s.user_id
              JOIN biz_question q ON q.id = wb.question_id
             WHERE s.school_id = #{schoolId}
               AND s.coach_id = #{coachId}
               AND q.subject IN (1, 4)
               <if test="studentId != null">
                 AND s.id = #{studentId}
               </if>
          GROUP BY s.id, q.subject
          ORDER BY s.id ASC, q.subject ASC
             LIMIT 200
            </script>
            """)
    List<WrongSubjectRow> selectWrongCountsBySubject(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId,
            @Param("studentId") Long studentId);

    @Select("""
            <script>
            SELECT er.id AS id,
                   er.student_id AS studentId,
                   er.exam_subject AS examSubject,
                   er.status AS status,
                   er.exam_score AS examScore,
                   er.exam_date AS examDate
              FROM biz_exam_registration er
              JOIN sys_student s ON s.id = er.student_id
             WHERE er.school_id = #{schoolId}
               AND s.school_id = #{schoolId}
               AND s.coach_id = #{coachId}
               <if test="studentId != null">
                 AND s.id = #{studentId}
               </if>
          ORDER BY er.exam_date DESC, er.id DESC
             LIMIT 1000
            </script>
            """)
    List<RealExamRow> selectRealExams(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId,
            @Param("studentId") Long studentId);

    @Select("""
            <script>
            SELECT t.student_id AS studentId,
                   t.subject_type AS subjectType,
                   t.training_date AS trainingDate,
                   t.duration_hours AS durationHours,
                   t.score AS score
              FROM biz_training t
              JOIN sys_student s ON s.id = t.student_id
             WHERE t.school_id = #{schoolId}
               AND s.school_id = #{schoolId}
               AND s.coach_id = #{coachId}
               AND t.training_date &gt;= #{fromDate}
               AND t.training_date &lt;= #{cutoffDate}
               <if test="studentId != null">
                 AND s.id = #{studentId}
               </if>
          ORDER BY t.training_date DESC, t.id DESC
             LIMIT 2000
            </script>
            """)
    List<TrainingRow> selectTrainings(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId,
            @Param("studentId") Long studentId,
            @Param("fromDate") LocalDate fromDate,
            @Param("cutoffDate") LocalDate cutoffDate);

    @Select("""
            <script>
            SELECT s.id AS studentId,
                   (SELECT MAX(t.training_date)
                      FROM biz_training t
                     WHERE t.student_id = s.id AND t.school_id = #{schoolId}
                       AND t.training_date &lt;= #{cutoffDate}) AS lastTrainingDate,
                   (SELECT MAX(a.appointment_time)
                      FROM biz_appointment a
                     WHERE a.student_id = s.id AND a.school_id = #{schoolId}
                       AND a.appointment_time &lt;= #{cutoff}) AS lastAppointmentAt,
                   (SELECT MAX(m.create_time)
                      FROM biz_mock_exam m
                     WHERE m.user_id = s.user_id
                       AND m.create_time &lt;= #{cutoff}) AS lastMockAt,
                   (SELECT COUNT(*)
                      FROM biz_appointment a2
                     WHERE a2.student_id = s.id AND a2.school_id = #{schoolId}
                       AND a2.status IN ('BOOKED', 'CHECKED_IN')
                       AND a2.appointment_time &gt;= #{cutoff}) AS upcomingAppointmentCount
              FROM sys_student s
             WHERE s.school_id = #{schoolId}
               AND s.coach_id = #{coachId}
               <if test="studentId != null">
                 AND s.id = #{studentId}
               </if>
          ORDER BY s.id ASC
             LIMIT 100
            </script>
            """)
    List<ActivityRow> selectActivities(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId,
            @Param("studentId") Long studentId,
            @Param("cutoff") LocalDateTime cutoff,
            @Param("cutoffDate") LocalDate cutoffDate);
}
