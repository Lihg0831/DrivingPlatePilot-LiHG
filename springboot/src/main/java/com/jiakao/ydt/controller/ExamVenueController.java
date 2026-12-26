package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.dto.GeoPointDto;
import com.jiakao.ydt.dto.RoutePlanningResultDto;
import com.jiakao.ydt.entity.BizExamRoute;
import com.jiakao.ydt.entity.BizExamVenue;
import com.jiakao.ydt.mapper.BizExamRouteMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.service.AmapDirectionService;
import com.jiakao.ydt.service.AmapGeocodeService;
import com.jiakao.ydt.service.ExamVenueQueryService;
import com.jiakao.ydt.venueai.service.VenueRouteTipsCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.lang.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Objects;

/**
 * 考场与线路图
 */
@RestController
@RequestMapping("/exam-venues")
public class ExamVenueController {

    private static final Logger log = LoggerFactory.getLogger(ExamVenueController.class);

    private final BizExamVenueMapper venueMapper;
    private final BizExamRouteMapper routeMapper;
    private final AmapGeocodeService amapGeocodeService;
    private final AmapDirectionService amapDirectionService;
    private final ExamVenueQueryService examVenueQueryService;
    @Nullable
    private final VenueRouteTipsCache venueRouteTipsCache;

    @Autowired
    public ExamVenueController(
            BizExamVenueMapper venueMapper,
            BizExamRouteMapper routeMapper,
            AmapGeocodeService amapGeocodeService,
            AmapDirectionService amapDirectionService,
            ExamVenueQueryService examVenueQueryService,
            ObjectProvider<VenueRouteTipsCache> tipsCacheProvider) {
        this(
                venueMapper,
                routeMapper,
                amapGeocodeService,
                amapDirectionService,
                examVenueQueryService,
                tipsCacheProvider == null ? null : tipsCacheProvider.getIfAvailable());
    }

    public ExamVenueController(
            BizExamVenueMapper venueMapper,
            BizExamRouteMapper routeMapper,
            AmapGeocodeService amapGeocodeService,
            AmapDirectionService amapDirectionService,
            ExamVenueQueryService examVenueQueryService) {
        this(venueMapper, routeMapper, amapGeocodeService, amapDirectionService, examVenueQueryService, (VenueRouteTipsCache) null);
    }

    public ExamVenueController(
            BizExamVenueMapper venueMapper,
            BizExamRouteMapper routeMapper,
            AmapGeocodeService amapGeocodeService,
            AmapDirectionService amapDirectionService,
            ExamVenueQueryService examVenueQueryService,
            @Nullable VenueRouteTipsCache venueRouteTipsCache) {
        this.venueMapper = venueMapper;
        this.routeMapper = routeMapper;
        this.amapGeocodeService = amapGeocodeService;
        this.amapDirectionService = amapDirectionService;
        this.examVenueQueryService = examVenueQueryService;
        this.venueRouteTipsCache = venueRouteTipsCache;
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public R<Page<BizExamVenue>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "100") long size,
            @RequestParam(required = false) String keyword) {
        return R.ok(examVenueQueryService.page(current, size, keyword));
    }

    /**
     * 根据地址调用高德地理编码，用于维护考场坐标或地图展示（路径避免与 /{venueId} 冲突）。
     */
    @GetMapping("/address-geocode")
    @PreAuthorize("isAuthenticated()")
    public R<GeoPointDto> geocode(@RequestParam String address) {
        GeoPointDto point = amapGeocodeService.geocode(address);
        return point != null
                ? R.ok(point)
                : R.fail(ResultCode.BAD_REQUEST.getCode(), "地理编码失败，请检查地址或高德 Key 配置");
    }

    @GetMapping("/{venueId}/routes")
    @PreAuthorize("isAuthenticated()")
    public R<List<BizExamRoute>> routes(@PathVariable Long venueId) {
        return R.ok(examVenueQueryService.routes(venueId));
    }

    /**
     * 根据线路锚点调用高德 Web 路径规划（驾车优先，失败则步行分段），返回可绘制折线。
     */
    @GetMapping("/routes/{routeId}/planned-path")
    @PreAuthorize("isAuthenticated()")
    public R<RoutePlanningResultDto> plannedPath(@PathVariable Long routeId) {
        BizExamRoute route = routeMapper.selectById(routeId);
        if (route == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        RoutePlanningResultDto dto = amapDirectionService.planFromRoutePathJson(route.getRoutePathJson());
        if ("ERROR".equals(dto.getPlanMode())) {
            return R.fail(ResultCode.BAD_REQUEST.getCode(), dto.getAmapInfo());
        }
        return R.ok(dto);
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @CacheEvict(cacheNames = RedisCacheConfig.VENUES_PAGE, allEntries = true)
    public R<Void> createVenue(@RequestBody BizExamVenue v) {
        venueMapper.insert(v);
        return R.ok();
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @CacheEvict(cacheNames = RedisCacheConfig.VENUES_PAGE, allEntries = true)
    public R<Void> updateVenue(@PathVariable Long id, @RequestBody BizExamVenue v) {
        v.setId(id);
        venueMapper.updateById(v);
        evictVenueTipsQuietly(id);
        return R.ok();
    }

    @PostMapping("/{venueId}/routes")
    @PreAuthorize("hasRole('ADMIN')")
    @CacheEvict(cacheNames = RedisCacheConfig.VENUES_ROUTES, key = "#venueId")
    public R<Void> createRoute(@PathVariable Long venueId, @RequestBody BizExamRoute r) {
        r.setVenueId(venueId);
        routeMapper.insert(r);
        return R.ok();
    }

    @PutMapping("/routes/{routeId}")
    @PreAuthorize("hasRole('ADMIN')")
    @CacheEvict(cacheNames = RedisCacheConfig.VENUES_ROUTES, allEntries = true)
    public R<Void> updateRoute(@PathVariable Long routeId, @RequestBody BizExamRoute r) {
        r.setId(routeId);
        routeMapper.updateById(r);
        evictRouteTipsQuietly(routeId);
        return R.ok();
    }

    @DeleteMapping("/routes/{routeId}")
    @PreAuthorize("hasRole('ADMIN')")
    @CacheEvict(cacheNames = RedisCacheConfig.VENUES_ROUTES, allEntries = true)
    public R<Void> deleteRoute(@PathVariable Long routeId) {
        routeMapper.deleteById(routeId);
        evictRouteTipsQuietly(routeId);
        return R.ok();
    }

    private void evictRouteTipsQuietly(Long routeId) {
        if (venueRouteTipsCache == null || routeId == null) {
            return;
        }
        try {
            venueRouteTipsCache.evictByRouteId(routeId);
        } catch (RuntimeException ex) {
            log.warn("venue_tips_evict_route_failed routeId={} errorType={}",
                    routeId, ex.getClass().getSimpleName());
        }
    }

    private void evictVenueTipsQuietly(Long venueId) {
        if (venueRouteTipsCache == null || venueId == null) {
            return;
        }
        try {
            List<BizExamRoute> routes = routeMapper.selectList(
                    new LambdaQueryWrapper<BizExamRoute>().eq(BizExamRoute::getVenueId, venueId));
            List<Long> routeIds = routes == null ? List.of() : routes.stream()
                    .filter(Objects::nonNull)
                    .map(BizExamRoute::getId)
                    .filter(Objects::nonNull)
                    .toList();
            venueRouteTipsCache.evictByVenueId(venueId, routeIds);
        } catch (RuntimeException ex) {
            log.warn("venue_tips_evict_venue_failed venueId={} errorType={}",
                    venueId, ex.getClass().getSimpleName());
        }
    }
}
