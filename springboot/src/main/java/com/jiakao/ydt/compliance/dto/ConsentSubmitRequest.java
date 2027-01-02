package com.jiakao.ydt.compliance.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class ConsentSubmitRequest {
    @NotEmpty(message = "请至少选择一项协议记录")
    @Valid
    private List<ConsentItem> items;

    @Data
    public static class ConsentItem {
        @NotBlank(message = "协议类型不能为空")
        private String docType;

        @NotBlank(message = "协议版本不能为空")
        private String version;

        private String action = "ACCEPT";
    }
}
