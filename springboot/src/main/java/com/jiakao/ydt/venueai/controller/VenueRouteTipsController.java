package com.jiakao.ydt.venueai.controller;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.venueai.dto.VenueRouteTipsRequest;
import com.jiakao.ydt.venueai.dto.VenueRouteTipsVO;
import com.jiakao.ydt.venueai.service.VenueRouteTipsService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * 考场线路 AI 3 分钟避坑清单控制器（#6A）。
 */
@RestController
@RequestMapping("/ai/venues")
public class VenueRouteTipsController {

    private final VenueRouteTipsService tipsService;
    private final AiRequestGuard requestGuard;

    public VenueRouteTipsController(
            VenueRouteTipsService tipsService,
            AiRequestGuard requestGuard) {
        this.tipsService = Objects.requireNonNull(tipsService, "tipsService");
        this.requestGuard = Objects.requireNonNull(requestGuard, "requestGuard");
    }

    @PostMapping("/routes/{routeId}/tips")
    @PreAuthorize("isAuthenticated()")
    public R<VenueRouteTipsVO> routeTips(
            @PathVariable Long routeId,
            @RequestBody(required = false) VenueRouteTipsRequest request) {
        SecurityUser user = SecurityUtils.requireUser();
        requestGuard.checkVenueTips(user);
        return R.ok(tipsService.getRouteTips(user, routeId, request));
    }
}
