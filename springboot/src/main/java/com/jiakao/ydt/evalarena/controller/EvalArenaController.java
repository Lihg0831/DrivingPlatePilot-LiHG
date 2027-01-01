package com.jiakao.ydt.evalarena.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.evalarena.dto.EvalArenaCaseVO;
import com.jiakao.ydt.evalarena.dto.EvalArenaMetaVO;
import com.jiakao.ydt.evalarena.dto.EvalArenaRunVO;
import com.jiakao.ydt.evalarena.dto.StartEvalArenaRunRequest;
import com.jiakao.ydt.evalarena.service.EvalArenaService;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * 管理员黄金评测竞技场接口（严格 {@code ADMIN} 隔离，遵循 ADR-0002 HTTP 200 + {@link R}）。
 */
@RestController
@RequestMapping("/admin/eval-arena")
@PreAuthorize("hasRole('ADMIN')")
public class EvalArenaController {

    private final EvalArenaService evalArenaService;

    public EvalArenaController(EvalArenaService evalArenaService) {
        this.evalArenaService = Objects.requireNonNull(evalArenaService, "evalArenaService");
    }

    @GetMapping("/meta")
    public R<EvalArenaMetaVO> meta() {
        return R.ok(evalArenaService.getMeta());
    }

    @PostMapping("/runs")
    public R<EvalArenaRunVO> startRun(@Valid @RequestBody StartEvalArenaRunRequest request) {
        return R.ok(evalArenaService.startRun(request, SecurityUtils.requireUser()));
    }

    @GetMapping("/runs")
    public R<Page<EvalArenaRunVO>> listRuns(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return R.ok(evalArenaService.listRuns(page, size));
    }

    @GetMapping("/runs/{id}")
    public R<EvalArenaRunVO> getRun(@PathVariable Long id) {
        return R.ok(evalArenaService.getRun(id));
    }

    @GetMapping("/runs/{id}/cases")
    public R<Page<EvalArenaCaseVO>> listCaseResults(
            @PathVariable Long id,
            @RequestParam(required = false) String arm,
            @RequestParam(required = false) Boolean passed,
            @RequestParam(required = false) String role,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return R.ok(evalArenaService.listCaseResults(id, arm, passed, role, page, size));
    }
}
