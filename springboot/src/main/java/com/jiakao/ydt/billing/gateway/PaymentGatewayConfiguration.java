package com.jiakao.ydt.billing.gateway;

import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

@Configuration
public class PaymentGatewayConfiguration {

    @Bean
    public AlipaySdkPaymentGateway alipaySdkPaymentGateway(PaymentProperties properties) {
        return new AlipaySdkPaymentGateway(properties);
    }

    @Bean
    public LocalSandboxMockPaymentGateway localSandboxMockPaymentGateway(
            PaymentProperties properties,
            @Value("${jwt.secret:}") String jwtSecret,
            ObjectProvider<BizPaymentTransactionMapper> txMapperProvider) {
        return new LocalSandboxMockPaymentGateway(
                properties,
                jwtSecret,
                txMapperProvider.getIfAvailable(),
                Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    @Bean
    public PaymentGatewayRouter paymentGatewayRouter(
            PaymentProperties properties,
            AlipaySdkPaymentGateway alipayGateway,
            LocalSandboxMockPaymentGateway mockGateway) {
        return new PaymentGatewayRouter(properties, alipayGateway, mockGateway);
    }
}
