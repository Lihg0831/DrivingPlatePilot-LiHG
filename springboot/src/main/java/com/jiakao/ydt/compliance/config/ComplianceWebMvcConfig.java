package com.jiakao.ydt.compliance.config;

import com.jiakao.ydt.compliance.service.ConsentGateInterceptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.lang.NonNull;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 注册 PIPL 合规同意门禁拦截器。
 */
@Configuration
public class ComplianceWebMvcConfig implements WebMvcConfigurer {

    private final ObjectProvider<ConsentGateInterceptor> consentGateInterceptorProvider;

    public ComplianceWebMvcConfig(ObjectProvider<ConsentGateInterceptor> consentGateInterceptorProvider) {
        this.consentGateInterceptorProvider = consentGateInterceptorProvider;
    }

    @Override
    public void addInterceptors(@NonNull InterceptorRegistry registry) {
        ConsentGateInterceptor interceptor = consentGateInterceptorProvider.getIfAvailable();
        if (interceptor != null) {
            registry.addInterceptor(interceptor).addPathPatterns("/**");
        }
    }
}
