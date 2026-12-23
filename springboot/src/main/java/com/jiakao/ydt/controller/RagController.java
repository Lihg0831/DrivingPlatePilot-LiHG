package com.jiakao.ydt.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.rag.dto.RagIndexRequest;
import com.jiakao.ydt.rag.dto.RagIndexResponse;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.dto.RagStatusResponse;
import com.jiakao.ydt.rag.service.RagIndexService;
import com.jiakao.ydt.rag.service.RagSearchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Administration endpoints for the driving question knowledge base.
 */
@RestController
@RequestMapping("/ai/rag")
@RequiredArgsConstructor
public class RagController {

    private final RagIndexService ragIndexService;
    private final RagSearchService ragSearchService;

    @GetMapping("/status")
    @PreAuthorize("hasRole('ADMIN')")
    public R<RagStatusResponse> status() {
        return R.ok(ragIndexService.status());
    }

    @PostMapping("/index")
    @PreAuthorize("hasRole('ADMIN')")
    public R<RagIndexResponse> index(@RequestBody(required = false) RagIndexRequest request) {
        return R.ok(ragIndexService.index(request));
    }

    @PostMapping("/index/async")
    @PreAuthorize("hasRole('ADMIN')")
    public R<RagStatusResponse> indexAsync(@RequestBody(required = false) RagIndexRequest request) {
        return R.ok(ragIndexService.startAsyncIndex(request));
    }

    @PostMapping("/search")
    public R<RagSearchResponse> search(@Valid @RequestBody RagSearchRequest request) {
        return R.ok(ragSearchService.search(request));
    }
}
