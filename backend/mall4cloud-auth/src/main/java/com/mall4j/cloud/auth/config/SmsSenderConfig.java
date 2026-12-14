package com.mall4j.cloud.auth.config;

import com.mall4j.cloud.auth.service.sms.DisabledSmsSender;
import com.mall4j.cloud.auth.service.sms.SmsSender;
import com.mall4j.cloud.auth.service.sms.TestSinkSmsSender;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SmsSenderConfig {
    @Bean
    @ConditionalOnProperty(name = "morrow.auth.sms.test-sink.enabled", havingValue = "true")
    public TestSinkSmsSender testSinkSmsSender() { return new TestSinkSmsSender(); }

    @Bean
    @ConditionalOnProperty(name = "morrow.auth.sms.test-sink.enabled", havingValue = "false", matchIfMissing = true)
    @ConditionalOnMissingBean(SmsSender.class)
    public SmsSender disabledSmsSender() { return new DisabledSmsSender(); }
}
