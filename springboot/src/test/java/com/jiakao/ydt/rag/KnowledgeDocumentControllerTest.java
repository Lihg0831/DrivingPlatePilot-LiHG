package com.jiakao.ydt.rag;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.controller.KnowledgeDocumentController;
import com.jiakao.ydt.rag.dto.KnowledgeChunkVO;
import com.jiakao.ydt.rag.dto.KnowledgeDocumentVO;
import com.jiakao.ydt.rag.service.KnowledgeDocumentService;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.multipart.MultipartFile;

import java.lang.reflect.Method;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KnowledgeDocumentControllerTest {

    @Test
    void classAndAllEndpointsRequireAdminRole() throws Exception {
        PreAuthorize classAuth = KnowledgeDocumentController.class.getAnnotation(PreAuthorize.class);
        assertThat(classAuth).isNotNull();
        assertThat(classAuth.value()).isEqualTo("hasRole('ADMIN')");

        Method[] endpoints = {
                KnowledgeDocumentController.class.getMethod("upload", MultipartFile.class, String.class,
                        String.class, Integer.class, Integer.class, Integer.class, boolean.class),
                KnowledgeDocumentController.class.getMethod("page", long.class, long.class, String.class,
                        String.class, Integer.class, String.class, Boolean.class),
                KnowledgeDocumentController.class.getMethod("chunks", Long.class, long.class, long.class),
                KnowledgeDocumentController.class.getMethod("toggleEnabled", Long.class, Map.class),
                KnowledgeDocumentController.class.getMethod("reindex", Long.class),
                KnowledgeDocumentController.class.getMethod("delete", Long.class),
        };
        for (Method m : endpoints) {
            PreAuthorize annotation = m.getAnnotation(PreAuthorize.class);
            assertThat(annotation).as("Method %s requires ADMIN", m.getName()).isNotNull();
            assertThat(annotation.value()).isEqualTo("hasRole('ADMIN')");
        }
    }

    @Test
    void endpointsDelegateCleanlyToService() {
        KnowledgeDocumentService service = mock(KnowledgeDocumentService.class);
        KnowledgeDocumentController controller = new KnowledgeDocumentController(service);

        Page<KnowledgeDocumentVO> docPage = new Page<>(1, 10);
        when(service.page(1, 10, "交规", "REGULATION", 1, "INDEXED", true)).thenReturn(docPage);
        R<Page<KnowledgeDocumentVO>> pageRes = controller.page(1, 10, "交规", "REGULATION", 1, "INDEXED", true);
        assertThat(pageRes.getCode()).isZero();
        assertThat(pageRes.getData()).isSameAs(docPage);

        Page<KnowledgeChunkVO> chunkPage = new Page<>(1, 20);
        when(service.chunks(5L, 1, 20)).thenReturn(chunkPage);
        assertThat(controller.chunks(5L, 1, 20).getData()).isSameAs(chunkPage);

        KnowledgeDocumentVO toggled = new KnowledgeDocumentVO(
                5L, "交规", "a.pdf", "PDF", 100L, "REGULATION", 1,
                500, 80, 2, 2, "INDEXED", false, null, null, null);
        when(service.setEnabled(5L, false)).thenReturn(toggled);
        assertThat(controller.toggleEnabled(5L, Map.of("enabled", false)).getData()).isSameAs(toggled);

        when(service.reindex(5L)).thenReturn(toggled);
        assertThat(controller.reindex(5L).getData()).isSameAs(toggled);

        R<Void> delRes = controller.delete(5L);
        assertThat(delRes.getCode()).isZero();
        verify(service).delete(5L);
    }
}
