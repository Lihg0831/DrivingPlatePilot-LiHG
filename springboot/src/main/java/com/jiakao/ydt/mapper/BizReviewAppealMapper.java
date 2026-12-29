package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.BizReviewAppeal;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BizReviewAppealMapper extends BaseMapper<BizReviewAppeal> {

    @Select("SELECT * FROM biz_review_appeal WHERE id = #{id} FOR UPDATE")
    BizReviewAppeal selectByIdForUpdate(@Param("id") Long id);
}
