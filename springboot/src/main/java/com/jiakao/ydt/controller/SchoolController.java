package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.dto.SchoolPublicCardVO;
import com.jiakao.ydt.dto.SchoolPublicDetailVO;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.service.SchoolCommandService;
import com.jiakao.ydt.service.SchoolQueryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/schools")
@RequiredArgsConstructor
public class SchoolController {

    private final SysSchoolMapper schoolMapper;
    private final SchoolQueryService schoolQueryService;
    private final SchoolCommandService schoolCommandService;

    @GetMapping("/public/list")
    public R<List<SysSchool>> publicList() {
        return R.ok(schoolQueryService.publicList());
    }

    @GetMapping("/public/rankings")
    public R<List<SchoolPublicCardVO>> publicRankings() {
        return R.ok(schoolQueryService.publicRankings());
    }

    @GetMapping("/public/{id}/detail")
    public R<SchoolPublicDetailVO> publicDetail(@PathVariable Long id) {
        return R.ok(schoolQueryService.publicDetail(id));
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public R<Page<SysSchool>> page(@RequestParam(defaultValue = "1") long current,
                                   @RequestParam(defaultValue = "10") long size) {
        return R.ok(schoolMapper.selectPage(new Page<>(current, size), new LambdaQueryWrapper<>()));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public R<Void> create(@Valid @RequestBody CreateSchoolBody body) {
        schoolCommandService.create(body);
        return R.ok();
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public R<Void> update(@PathVariable Long id, @RequestBody SysSchool school) {
        schoolCommandService.update(id, school);
        return R.ok();
    }

    @Data
    public static class CreateSchoolBody {
        @NotBlank(message = "驾校名称不能为空") private String name;
        private String city;
        private String shortName;
        private String licenseNo;
        private String address;
        private String contactPhone;
        private String contactEmail;
        private String contactName;
        private String workHours;
        private BigDecimal priceC1;
        private BigDecimal priceC2;
        @NotBlank(message = "登录名不能为空") private String username;
        @NotBlank(message = "登录密码不能为空") private String password;
    }
}
