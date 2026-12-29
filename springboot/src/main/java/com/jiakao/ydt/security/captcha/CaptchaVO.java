package com.jiakao.ydt.security.captcha;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 纯 SVG 图形验证码返回对象（§4.2）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CaptchaVO {
    private String captchaId;
    private String svgDataUri;
    private int expireSeconds;
}
