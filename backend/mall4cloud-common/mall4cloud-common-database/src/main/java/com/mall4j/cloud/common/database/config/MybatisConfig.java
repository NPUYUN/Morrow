package com.mall4j.cloud.common.database.config;

import com.github.pagehelper.PageInterceptor;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.util.Properties;

/**
 * @author FrozenWatermelon
 * @date 2020/6/24
 */
@Configuration
@MapperScan({ "com.mall4j.cloud.**.mapper" })
public class MybatisConfig {
    // PageHelper 2.1.0's Boot autoconfiguration references the removed legacy
    // MybatisAutoConfiguration class. Register the same 6.1.0 core plugin directly.
    @Bean
    public PageInterceptor pageInterceptor() {
        PageInterceptor interceptor = new PageInterceptor();
        interceptor.setProperties(new Properties());
        return interceptor;
    }
}
