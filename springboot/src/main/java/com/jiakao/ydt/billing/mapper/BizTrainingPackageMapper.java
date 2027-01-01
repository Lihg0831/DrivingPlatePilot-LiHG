package com.jiakao.ydt.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BizTrainingPackageMapper extends BaseMapper<BizTrainingPackage> {

    @Select("SELECT * FROM biz_training_package WHERE id = #{id} FOR UPDATE")
    BizTrainingPackage selectByIdForUpdate(@Param("id") Long id);
}
