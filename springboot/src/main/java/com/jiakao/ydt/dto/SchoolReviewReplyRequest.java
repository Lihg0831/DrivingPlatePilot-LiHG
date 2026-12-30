package com.jiakao.ydt.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 驾校官方回复学员评价入参（每条评价限回复一次，包 2 §6.2）。
 */
@Data
public class SchoolReviewReplyRequest {

    @NotBlank(message = "回复内容不能为空")
    @Size(min = 2, max = 500, message = "回复内容长度须在 2 到 500 字之间")
    @JsonAlias({"schoolReply", "content"})
    private String reply;
}
