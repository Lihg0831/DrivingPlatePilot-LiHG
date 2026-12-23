package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.rag.dto.KnowledgeChunkVO;
import com.jiakao.ydt.rag.dto.KnowledgeDocumentVO;
import com.jiakao.ydt.rag.service.KnowledgeDocumentService;
import com.jiakao.ydt.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * Admin-only endpoints for uploading, previewing chunks, toggling, reindexing, and deleting
 * general knowledge documents (PDF/DOCX/MD/TXT).
 */
@RestController
@RequestMapping("/ai/rag/documents")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class KnowledgeDocumentController {

    private final KnowledgeDocumentService documentService;

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public R<KnowledgeDocumentVO> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String title,
            @RequestParam(required = false, defaultValue = "GENERAL") String category,
            @RequestParam(required = false, defaultValue = "0") Integer subject,
            @RequestParam(required = false) Integer chunkSize,
            @RequestParam(required = false) Integer chunkOverlap,
            @RequestParam(required = false, defaultValue = "true") boolean autoIndex) {
        return R.ok(documentService.upload(
                file, title, category, subject, chunkSize, chunkOverlap, autoIndex, SecurityUtils.requireUser()));
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public R<Page<KnowledgeDocumentVO>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Integer subject,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Boolean enabled) {
        return R.ok(documentService.page(current, size, keyword, category, subject, status, enabled));
    }

    @GetMapping("/{id}/chunks")
    @PreAuthorize("hasRole('ADMIN')")
    public R<Page<KnowledgeChunkVO>> chunks(
            @PathVariable Long id,
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size) {
        return R.ok(documentService.chunks(id, current, size));
    }

    @PutMapping("/{id}/enabled")
    @PreAuthorize("hasRole('ADMIN')")
    public R<KnowledgeDocumentVO> toggleEnabled(
            @PathVariable Long id,
            @RequestBody Map<String, Object> body) {
        boolean enabled = body != null && Boolean.TRUE.equals(body.get("enabled"));
        return R.ok(documentService.setEnabled(id, enabled));
    }

    @PostMapping("/{id}/reindex")
    @PreAuthorize("hasRole('ADMIN')")
    public R<KnowledgeDocumentVO> reindex(@PathVariable Long id) {
        return R.ok(documentService.reindex(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public R<Void> delete(@PathVariable Long id) {
        documentService.delete(id);
        return R.ok();
    }
}
