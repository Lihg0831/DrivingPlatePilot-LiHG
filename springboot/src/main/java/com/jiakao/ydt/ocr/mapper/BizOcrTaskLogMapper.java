package com.jiakao.ydt.ocr.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.ocr.entity.BizOcrTaskLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * OCR 任务日志 Mapper 与审核对比只读投影查询（避免影响常规业务实体 schema-lag 兼容）。
 */
@Mapper
public interface BizOcrTaskLogMapper extends BaseMapper<BizOcrTaskLog> {

    @Select("SELECT ocr_task_id FROM sys_school WHERE id = #{schoolId}")
    Long findSchoolOcrTaskId(@Param("schoolId") Long schoolId);

    @Select("SELECT ocr_task_id FROM sys_coach WHERE id = #{coachId}")
    Long findCoachOcrTaskId(@Param("coachId") Long coachId);

    @Select("SELECT id_card_file_id AS idCardFileId, medical_cert_file_id AS medicalCertFileId, ocr_task_id AS ocrTaskId "
            + "FROM biz_enrollment WHERE id = #{enrollmentId}")
    EnrollmentOcrRefs findEnrollmentOcrRefs(@Param("enrollmentId") Long enrollmentId);

    record EnrollmentOcrRefs(Long idCardFileId, Long medicalCertFileId, Long ocrTaskId) {
    }
}
