package com.jiakao.ydt.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_user")
public class SysUser {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String username;
    @JsonIgnore
    private String password;
    private String phone;
    private String email;
    private String nickname;
    private String avatar;
    /** ADMIN / SCHOOL / COACH / STUDENT */
    private String roleCode;
    private Long schoolId;
    private Integer status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
