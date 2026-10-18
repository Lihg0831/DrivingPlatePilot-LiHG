package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.BizAppointment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BizAppointmentMapper extends BaseMapper<BizAppointment> {

    @Select("SELECT * FROM biz_appointment WHERE id = #{id} FOR UPDATE")
    BizAppointment selectByIdForUpdate(@Param("id") Long id);
}
