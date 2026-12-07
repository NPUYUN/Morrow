package com.mall4j.cloud.common.database.config;

import com.github.pagehelper.PageInterceptor;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.util.Collections;
import java.util.Properties;

/**
 * @author FrozenWatermelon
 * @date 2020/6/24
 */
@Configuration
@MapperScan({ "com.mall4j.cloud.**.mapper" })
public class MybatisConfig {

    // Keep PageHelper's core plugin without its starter's hard reference to the old
    // MybatisAutoConfiguration. MP collects this bean alongside the Leaf interceptor.
    @Bean
    public PageInterceptor pageInterceptor(Environment environment) {
        Properties properties = new Properties();
        properties.putAll(Binder.get(environment)
                .bind("pagehelper", Bindable.mapOf(String.class, String.class))
                .orElse(Collections.emptyMap()));
        PageInterceptor interceptor = new PageInterceptor();
        interceptor.setProperties(properties);
        return interceptor;
    }
}
