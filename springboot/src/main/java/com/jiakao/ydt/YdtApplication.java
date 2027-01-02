package com.jiakao.ydt;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;

/**
 * 驾考一点通 - 后端启动类
 */
@SpringBootApplication
@MapperScan({
    "com.jiakao.ydt.mapper",
    "com.jiakao.ydt.alert.mapper",
    "com.jiakao.ydt.chat.mapper",
    "com.jiakao.ydt.feedback.mapper",
    "com.jiakao.ydt.reviewinsight.mapper",
    "com.jiakao.ydt.billing.mapper",
    "com.jiakao.ydt.studyplus.mapper",
    "com.jiakao.ydt.extnotify.mapper",
    "com.jiakao.ydt.finops.mapper",
    "com.jiakao.ydt.evalarena.mapper",
    "com.jiakao.ydt.sms.mapper",
    "com.jiakao.ydt.ocr.mapper",
    "com.jiakao.ydt.insurance.mapper",
    "com.jiakao.ydt.compliance.mapper"
})
@EnableMethodSecurity
@EnableCaching
@EnableScheduling
public class YdtApplication {

    public static void main(String[] args) {
        SpringApplication.run(YdtApplication.class, args);
    }
}
