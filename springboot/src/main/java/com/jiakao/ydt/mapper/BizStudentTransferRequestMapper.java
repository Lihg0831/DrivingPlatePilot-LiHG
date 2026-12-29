package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.BizStudentTransferRequest;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BizStudentTransferRequestMapper extends BaseMapper<BizStudentTransferRequest> {

    @Select("SELECT * FROM biz_student_transfer_request WHERE id = #{id} FOR UPDATE")
    BizStudentTransferRequest selectByIdForUpdate(@Param("id") Long id);
}
