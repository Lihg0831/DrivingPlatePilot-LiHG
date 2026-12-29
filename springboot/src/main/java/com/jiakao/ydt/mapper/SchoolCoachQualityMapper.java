package com.jiakao.ydt.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 驾校端 Agent v2 与实时教练质量监测引擎共用的只读全景取证 Mapper（严格绑定 schoolId）。
 */
@Mapper
public interface SchoolCoachQualityMapper {

    record CoachBaseRow(
            Long coachId,
            Long userId,
            String displayName,
            String specialty,
            LocalDateTime createTime) {
    }

    record CoachReviewItemRow(
            Long coachId,
            Integer coachStars,
            Integer schoolStars,
            String content,
            LocalDateTime createTime) {
    }

    record SchoolStudentActivityRow(
            Long studentId,
            Long userId,
            Long coachId,
            Integer learningStage,
            LocalDate enrollDate,
            LocalDateTime createTime,
            LocalDate lastTrainingDate,
            LocalDateTime lastAppointmentAt,
            LocalDateTime lastMockAt) {
    }

    record SchoolRealExamRow(
            Long studentId,
            Long coachId,
            String examSubject,
            String status,
            Integer examScore,
            LocalDate examDate) {
    }

    record CoachTrainingAggRow(
            Long coachId,
            Integer recent14dCount,
            BigDecimal recent14dHours,
            Integer upcomingAppointmentCount) {
    }

    record CoachTheoryAggRow(
            Long coachId,
            Integer attempts,
            BigDecimal averageScore,
            BigDecimal passRate) {
    }

    record StatusCountRow(
            String status,
            Integer count) {
    }

    @Select("""
            SELECT DISTINCT u.id
              FROM sys_user u
              LEFT JOIN sys_school sc ON sc.user_id = u.id
             WHERE u.role_code = 'SCHOOL'
               AND u.status = 1
               AND (u.school_id = #{schoolId} OR sc.id = #{schoolId})
          ORDER BY u.id ASC
             LIMIT 20
            """)
    List<Long> selectActiveSchoolUserIds(@Param("schoolId") Long schoolId);

    @Select("""
            <script>
            SELECT c.id AS coachId,
                   c.user_id AS userId,
                   COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
                   c.specialty AS specialty,
                   c.create_time AS createTime
              FROM sys_coach c
              JOIN sys_user u ON u.id = c.user_id
             WHERE c.school_id = #{schoolId}
               AND u.status = 1
               <if test="coachId != null">
                 AND c.id = #{coachId}
               </if>
          ORDER BY c.id ASC
             LIMIT 100
            </script>
            """)
    List<CoachBaseRow> selectCoaches(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId);

    @Select("""
            <script>
            SELECT r.coach_id AS coachId,
                   r.coach_stars AS coachStars,
                   r.school_stars AS schoolStars,
                   r.content AS content,
                   r.create_time AS createTime
              FROM biz_review r
             WHERE r.school_id = #{schoolId}
               AND r.hidden = 0
               AND r.coach_id IS NOT NULL
               AND r.create_time &gt;= #{from}
               AND r.create_time &lt;= #{cutoff}
               <if test="coachId != null">
                 AND r.coach_id = #{coachId}
               </if>
          ORDER BY r.create_time DESC, r.student_user_id DESC
             LIMIT 2000
            </script>
            """)
    List<CoachReviewItemRow> selectCoachReviews(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId,
            @Param("from") LocalDateTime from,
            @Param("cutoff") LocalDateTime cutoff);

    @Select("""
            <script>
            SELECT s.id AS studentId,
                   s.user_id AS userId,
                   s.coach_id AS coachId,
                   COALESCE(s.learning_stage, 1) AS learningStage,
                   s.enroll_date AS enrollDate,
                   s.create_time AS createTime,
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
                       AND m.create_time &lt;= #{cutoff}) AS lastMockAt
              FROM sys_student s
             WHERE s.school_id = #{schoolId}
               AND s.coach_id IS NOT NULL
               <if test="coachId != null">
                 AND s.coach_id = #{coachId}
               </if>
          ORDER BY s.coach_id ASC, s.id ASC
             LIMIT 2000
            </script>
            """)
    List<SchoolStudentActivityRow> selectAssignedStudents(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId,
            @Param("cutoff") LocalDateTime cutoff,
            @Param("cutoffDate") LocalDate cutoffDate);

    @Select("""
            SELECT COUNT(*)
              FROM sys_student s
             WHERE s.school_id = #{schoolId}
               AND s.coach_id IS NULL
            """)
    Integer countUnassignedStudents(@Param("schoolId") Long schoolId);

    @Select("""
            <script>
            SELECT er.student_id AS studentId,
                   s.coach_id AS coachId,
                   er.exam_subject AS examSubject,
                   er.status AS status,
                   er.exam_score AS examScore,
                   er.exam_date AS examDate
              FROM biz_exam_registration er
              JOIN sys_student s ON s.id = er.student_id
             WHERE er.school_id = #{schoolId}
               AND s.school_id = #{schoolId}
               AND s.coach_id IS NOT NULL
               <if test="coachId != null">
                 AND s.coach_id = #{coachId}
               </if>
          ORDER BY er.exam_date DESC, er.id DESC
             LIMIT 3000
            </script>
            """)
    List<SchoolRealExamRow> selectRealExams(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId);

    @Select("""
            <script>
            SELECT c.id AS coachId,
                   (SELECT COUNT(*)
                      FROM biz_training t
                     WHERE t.school_id = #{schoolId}
                       AND t.coach_id = c.id
                       AND t.training_date &gt;= #{recent14dFrom}
                       AND t.training_date &lt;= #{cutoffDate}) AS recent14dCount,
                   (SELECT COALESCE(SUM(t2.duration_hours), 0)
                      FROM biz_training t2
                     WHERE t2.school_id = #{schoolId}
                       AND t2.coach_id = c.id
                       AND t2.training_date &gt;= #{recent14dFrom}
                       AND t2.training_date &lt;= #{cutoffDate}) AS recent14dHours,
                   (SELECT COUNT(*)
                      FROM biz_appointment a
                     WHERE a.school_id = #{schoolId}
                       AND a.coach_id = c.id
                       AND a.status IN ('BOOKED', 'CHECKED_IN')
                       AND a.appointment_time &gt;= #{cutoff}) AS upcomingAppointmentCount
              FROM sys_coach c
             WHERE c.school_id = #{schoolId}
               <if test="coachId != null">
                 AND c.id = #{coachId}
               </if>
          ORDER BY c.id ASC
             LIMIT 100
            </script>
            """)
    List<CoachTrainingAggRow> selectCoachTrainings(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId,
            @Param("recent14dFrom") LocalDate recent14dFrom,
            @Param("cutoffDate") LocalDate cutoffDate,
            @Param("cutoff") LocalDateTime cutoff);

    @Select("""
            <script>
            SELECT s.coach_id AS coachId,
                   COUNT(m.id) AS attempts,
                   ROUND(AVG(m.score), 1) AS averageScore,
                   ROUND(AVG(CASE WHEN m.score &gt;= 90 THEN 100.0 ELSE 0.0 END), 1) AS passRate
              FROM sys_student s
              JOIN biz_mock_exam m ON m.user_id = s.user_id
             WHERE s.school_id = #{schoolId}
               AND s.coach_id IS NOT NULL
               AND m.create_time &gt;= #{from}
               AND m.create_time &lt;= #{cutoff}
               <if test="coachId != null">
                 AND s.coach_id = #{coachId}
               </if>
          GROUP BY s.coach_id
          ORDER BY s.coach_id ASC
             LIMIT 100
            </script>
            """)
    List<CoachTheoryAggRow> selectCoachTheoryStats(
            @Param("schoolId") Long schoolId,
            @Param("coachId") Long coachId,
            @Param("from") LocalDateTime from,
            @Param("cutoff") LocalDateTime cutoff);

    @Select("""
            SELECT status AS status, COUNT(*) AS count
              FROM biz_enrollment
             WHERE school_id = #{schoolId}
          GROUP BY status
          ORDER BY status ASC
            """)
    List<StatusCountRow> selectEnrollmentStatusCounts(@Param("schoolId") Long schoolId);
}
