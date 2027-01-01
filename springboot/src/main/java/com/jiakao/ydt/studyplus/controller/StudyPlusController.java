package com.jiakao.ydt.studyplus.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.studyplus.dto.OfflinePackVO;
import com.jiakao.ydt.studyplus.dto.OfflineSyncRequest;
import com.jiakao.ydt.studyplus.dto.OfflineSyncVO;
import com.jiakao.ydt.studyplus.dto.PracticeProgressRequest;
import com.jiakao.ydt.studyplus.dto.PracticeProgressVO;
import com.jiakao.ydt.studyplus.dto.StudyCatalogVO;
import com.jiakao.ydt.studyplus.dto.StudyCheckinRequest;
import com.jiakao.ydt.studyplus.dto.StudyHeatmapVO;
import com.jiakao.ydt.studyplus.dto.StudyMnemonicRequest;
import com.jiakao.ydt.studyplus.dto.StudyMnemonicVO;
import com.jiakao.ydt.studyplus.dto.StudyQuestionPageVO;
import com.jiakao.ydt.studyplus.service.StudyPlusService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * 多车型/地区/专项刷题增强、顺序断点、背题口诀、打卡热力图与 PWA 离线同步接口。
 */
@RestController
@RequestMapping("/study-plus")
public class StudyPlusController {

    private final StudyPlusService studyPlusService;
    @Nullable
    private final PublicRateLimitGuard publicRateLimitGuard;

    @Autowired
    public StudyPlusController(
            StudyPlusService studyPlusService,
            ObjectProvider<PublicRateLimitGuard> rateLimitGuardProvider) {
        this(studyPlusService, rateLimitGuardProvider == null ? null : rateLimitGuardProvider.getIfAvailable());
    }

    public StudyPlusController(StudyPlusService studyPlusService) {
        this(studyPlusService, (PublicRateLimitGuard) null);
    }

    public StudyPlusController(
            StudyPlusService studyPlusService,
            @Nullable PublicRateLimitGuard publicRateLimitGuard) {
        this.studyPlusService = Objects.requireNonNull(studyPlusService, "studyPlusService");
        this.publicRateLimitGuard = publicRateLimitGuard;
    }

    @GetMapping("/catalog")
    public R<StudyCatalogVO> catalog(HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkStudyPlusPublic(request);
        }
        return R.ok(studyPlusService.catalog());
    }

    @GetMapping("/questions")
    public R<StudyQuestionPageVO> questions(
            @RequestParam(defaultValue = "1") Integer subject,
            @RequestParam(required = false, defaultValue = "ALL") String licenseType,
            @RequestParam(required = false, defaultValue = "ALL") String regionCode,
            @RequestParam(required = false, defaultValue = "ALL") String specialTopic,
            @RequestParam(required = false, defaultValue = "SEQUENTIAL") String mode,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkStudyPlusPublic(request);
        }
        SecurityUser current = SecurityUtils.currentUser();
        return R.ok(studyPlusService.questions(
                current, subject, licenseType, regionCode, specialTopic, mode, offset, limit));
    }

    @PostMapping("/mnemonic")
    public R<StudyMnemonicVO> mnemonic(
            @Valid @RequestBody StudyMnemonicRequest req,
            HttpServletRequest request) {
        SecurityUser current = SecurityUtils.currentUser();
        Long userId = current == null ? null : current.getId();
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkStudyPlusMnemonic(userId, request);
        }
        return R.ok(studyPlusService.mnemonic(current, req));
    }

    @GetMapping("/progress")
    @PreAuthorize("isAuthenticated()")
    public R<PracticeProgressVO> getProgress(
            @RequestParam(defaultValue = "1") Integer subject,
            @RequestParam(required = false, defaultValue = "C1") String licenseType,
            @RequestParam(required = false, defaultValue = "ALL") String regionCode,
            @RequestParam(required = false, defaultValue = "ALL") String specialTopic,
            @RequestParam(required = false) String practiceMode,
            @RequestParam(required = false) String mode) {
        String effectiveMode = (practiceMode != null && !practiceMode.isBlank()) ? practiceMode : mode;
        return R.ok(studyPlusService.getProgress(
                SecurityUtils.requireUser().getId(),
                subject,
                licenseType,
                regionCode,
                specialTopic,
                effectiveMode));
    }

    @PutMapping("/progress")
    @PreAuthorize("isAuthenticated()")
    public R<PracticeProgressVO> saveProgress(@Valid @RequestBody PracticeProgressRequest req) {
        return R.ok(studyPlusService.saveProgress(SecurityUtils.requireUser().getId(), req));
    }

    @PostMapping("/checkin")
    @PreAuthorize("isAuthenticated()")
    public R<StudyHeatmapVO> checkin(@Valid @RequestBody(required = false) StudyCheckinRequest req) {
        return R.ok(studyPlusService.checkin(SecurityUtils.requireUser().getId(), req));
    }

    @GetMapping("/heatmap")
    @PreAuthorize("isAuthenticated()")
    public R<StudyHeatmapVO> heatmap(@RequestParam(defaultValue = "180") int days) {
        return R.ok(studyPlusService.heatmap(SecurityUtils.requireUser().getId(), days));
    }

    @GetMapping("/offline-pack")
    public R<OfflinePackVO> offlinePack(
            @RequestParam(defaultValue = "1") Integer subject,
            @RequestParam(required = false, defaultValue = "C1") String licenseType,
            @RequestParam(required = false, defaultValue = "ALL") String regionCode,
            @RequestParam(defaultValue = "300") int limit,
            HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkStudyPlusPublic(request);
        }
        return R.ok(studyPlusService.offlinePack(
                SecurityUtils.currentUser(), subject, licenseType, regionCode, limit));
    }

    @PostMapping("/offline-sync")
    @PreAuthorize("hasRole('STUDENT')")
    public R<OfflineSyncVO> offlineSync(@Valid @RequestBody OfflineSyncRequest req) {
        return R.ok(studyPlusService.offlineSync(SecurityUtils.requireUser().getId(), req));
    }
}
