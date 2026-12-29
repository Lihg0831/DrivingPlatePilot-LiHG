package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.event.ChatRelationshipEvent;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.controller.SchoolController;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 驾校管理写路径服务（SPEC-02B FR-2B-02）。
 */
@Service
@RequiredArgsConstructor
public class SchoolCommandService {

    private final SysSchoolMapper schoolMapper;
    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    @Autowired(required = false)
    private ApplicationEventPublisher eventPublisher;

    @Transactional(rollbackFor = Exception.class)
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_LIST, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL, allEntries = true)
    })
    public void create(SchoolController.CreateSchoolBody body) {
        Long c = userMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, body.getUsername()));
        if (c != null && c > 0) {
            throw new BusinessException("Username already exists");
        }
        SysUser u = new SysUser();
        u.setUsername(body.getUsername());
        u.setPassword(passwordEncoder.encode(body.getPassword()));
        u.setPhone(body.getContactPhone());
        u.setNickname(body.getContactName());
        u.setRoleCode(Roles.SCHOOL);
        u.setStatus(1);
        userMapper.insert(u);

        SysSchool s = new SysSchool();
        s.setName(body.getName());
        s.setCity(body.getCity());
        s.setShortName(body.getShortName());
        s.setLicenseNo(body.getLicenseNo());
        s.setAddress(body.getAddress());
        s.setContactPhone(body.getContactPhone());
        s.setContactEmail(body.getContactEmail());
        s.setContactName(body.getContactName());
        s.setWorkHours(body.getWorkHours());
        s.setPriceC1(body.getPriceC1());
        s.setPriceC2(body.getPriceC2());
        s.setUserId(u.getId());
        s.setStatus(1);
        s.setAuditStatus(OnboardingAuditService.STATUS_APPROVED);
        schoolMapper.insert(s);
        u.setSchoolId(s.getId());
        userMapper.updateById(u);
        if (eventPublisher != null) {
            eventPublisher.publishEvent(ChatRelationshipEvent.schoolCreated(s.getId()));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_LIST, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL, key = "#id")
    })
    public void update(Long id, SysSchool school) {
        school.setId(id);
        school.setUserId(null);
        schoolMapper.updateById(school);
        if (eventPublisher != null && school.getStatus() != null) {
            eventPublisher.publishEvent(ChatRelationshipEvent.schoolStatusChanged(id, school.getStatus()));
        }
    }
}
