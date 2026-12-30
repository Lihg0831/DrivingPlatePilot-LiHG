package com.jiakao.ydt.dto;

import com.jiakao.ydt.entity.SysUser;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Allow-list for administrator/school user lists. Password is deliberately
 * absent instead of relying only on entity serialization annotations.
 */
@Data
public class UserListVO {
    private Long id;
    private String username;
    private String phone;
    private String email;
    private String nickname;
    private String avatar;
    private String roleCode;
    private Long schoolId;
    private String schoolName;
    private Integer status;
    private Long studentRowId;
    private Integer learningStage;
    private Long coachId;
    private String coachNickname;
    private String auditStatus;
    private String auditRemark;
    private String invitedByCode;
    private String licenseAttachmentUrl;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public static UserListVO from(SysUser user) {
        UserListVO vo = new UserListVO();
        vo.id = user.getId();
        vo.username = user.getUsername();
        vo.phone = user.getPhone();
        vo.email = user.getEmail();
        vo.nickname = user.getNickname();
        vo.avatar = user.getAvatar();
        vo.roleCode = user.getRoleCode();
        vo.schoolId = user.getSchoolId();
        vo.status = user.getStatus();
        vo.createTime = user.getCreateTime();
        vo.updateTime = user.getUpdateTime();
        return vo;
    }
}
