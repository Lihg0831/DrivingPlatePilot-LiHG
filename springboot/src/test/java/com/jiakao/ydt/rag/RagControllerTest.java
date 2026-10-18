package com.jiakao.ydt.rag;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.controller.RagController;
import com.jiakao.ydt.rag.dto.RagStatusResponse;
import com.jiakao.ydt.rag.service.RagIndexService;
import com.jiakao.ydt.rag.service.RagSearchService;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RagControllerTest {

    @Test
    void statusEndpointIsAdminOnly() throws Exception {
        Method method = RagController.class.getMethod("status");

        PreAuthorize annotation = method.getAnnotation(PreAuthorize.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).isEqualTo("hasRole('ADMIN')");
    }

    @Test
    void statusEndpointReturnsTheIndexServiceSnapshot() {
        RagIndexService indexService = mock(RagIndexService.class);
        RagStatusResponse expected = new RagStatusResponse(
                true, "ydt_driving_knowledge", "SUCCEEDED", false,
                1, true, 100, 100, 0, 250L, null, null, null);
        when(indexService.status()).thenReturn(expected);
        RagController controller = new RagController(indexService, mock(RagSearchService.class));

        R<RagStatusResponse> result = controller.status();

        assertThat(result.getCode()).isZero();
        assertThat(result.getData()).isSameAs(expected);
    }
}
