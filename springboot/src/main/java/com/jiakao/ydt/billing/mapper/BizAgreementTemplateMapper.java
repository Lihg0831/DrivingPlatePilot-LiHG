package com.jiakao.ydt.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.billing.entity.BizAgreementTemplate;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface BizAgreementTemplateMapper extends BaseMapper<BizAgreementTemplate> {

    @Update("UPDATE biz_agreement_template SET is_default = 0 "
            + "WHERE school_id = #{schoolId} AND is_default = 1 AND id <> #{excludeId}")
    int clearDefaultForSchool(@Param("schoolId") Long schoolId, @Param("excludeId") Long excludeId);
}
