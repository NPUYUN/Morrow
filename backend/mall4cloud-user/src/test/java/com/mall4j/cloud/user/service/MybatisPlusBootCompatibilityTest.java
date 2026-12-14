package com.mall4j.cloud.user.service;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.github.pagehelper.PageInterceptor;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.common.database.config.MybatisConfig;
import com.mall4j.cloud.common.database.interceptor.GeneratedKeyInterceptor;
import com.mall4j.cloud.common.database.annotations.DistributedId;
import com.mall4j.cloud.common.model.BaseModel;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.user.mapper.ConsumerAddressReadMapper;
import com.mall4j.cloud.user.mapper.UserAddrMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.annotations.Insert;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.util.ClassUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Objects;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.FileSystemResource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** Real Boot autoconfiguration and production mapper scan, without external services. */
class MybatisPlusBootCompatibilityTest {
    @Test void bootCanRegisterPersistenceAutoConfigurationsWithoutTheOldMybatisClass() {
        var loader=getClass().getClassLoader();
        assertThat(ClassUtils.isPresent("org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration",loader)).isFalse();
        var registry=new DefaultListableBeanFactory();
        var reader=new AnnotatedBeanDefinitionReader(registry);
        boolean mpFound=false;
        for(String candidate:ImportCandidates.load(AutoConfiguration.class,loader)) {
            if(candidate.startsWith("com.baomidou.mybatisplus.autoconfigure.")
                    || candidate.startsWith("com.github.pagehelper.autoconfigure.")) {
                // Match full Boot registration, which reads annotation class values.
                // PageHelper's old starter throws here even though the narrowed runner passed.
                reader.register(ClassUtils.resolveClassName(candidate,loader));
                if(candidate.equals(MybatisPlusAutoConfiguration.class.getName()))mpFound=true;
            }
        }
        assertThat(mpFound).isTrue();
        assertThat(ClassUtils.isPresent("com.github.pagehelper.autoconfigure.PageHelperAutoConfiguration",loader)).isFalse();
    }

    @Test void bootRegistersOneMpFactoryWithLegacyXmlAndBothExistingInterceptors() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        DataSourceTransactionManagerAutoConfiguration.class, MybatisPlusAutoConfiguration.class))
                .withUserConfiguration(Beans.class)
                .withInitializer(context -> {
                    Path directory=Path.of(System.getProperty("user.dir")).toAbsolutePath();
                    while(directory!=null && !Files.isRegularFile(directory.resolve("infra/local/nacos/application.yml")))
                        directory=directory.getParent();
                    var yaml=new YamlPropertiesFactoryBean();
                    yaml.setResources(new FileSystemResource(Objects.requireNonNull(directory)
                            .resolve("infra/local/nacos/application.yml")));
                    var values=new LinkedHashMap<String,Object>();
                    Objects.requireNonNull(yaml.getObject()).forEach((name,value) -> {
                        if(name.toString().startsWith("mybatis"))values.put(name.toString(),value);
                    });
                    context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("production-mybatis-template",values));
                })
                .withPropertyValues("spring.datasource.url=jdbc:h2:mem:mpboot;MODE=MySQL;NON_KEYWORDS=USER",
                        "spring.datasource.username=sa", "spring.datasource.password=")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(SqlSessionFactory.class)
                            .hasSingleBean(SqlSessionTemplate.class);
                    var factory=context.getBean(SqlSessionFactory.class);
                    assertThat(factory.getConfiguration()).isInstanceOf(MybatisConfiguration.class);
                    assertThat(factory.getConfiguration().isMapUnderscoreToCamelCase()).isTrue();
                    assertThat(factory.getConfiguration().hasStatement(UserAddrMapper.class.getName()+".list")).isTrue();
                    assertThat(factory.getConfiguration().hasStatement(ConsumerAddressReadMapper.class.getName()+".selectList")).isTrue();
                    assertThat(factory.getConfiguration().getInterceptors().stream()
                            .filter(PageInterceptor.class::isInstance).count()).isEqualTo(1);
                    assertThat(factory.getConfiguration().getInterceptors().stream()
                            .filter(GeneratedKeyInterceptor.class::isInstance).count()).isEqualTo(1);
                    assertThat(context).hasSingleBean(ConsumerAddressReadMapper.class).hasSingleBean(UserAddrMapper.class);
                    // Execute a real mapped insert through the production ID interceptor.
                    factory.getConfiguration().addMapper(LeafMapper.class);
                    var jdbc=new JdbcTemplate(context.getBean(DataSource.class));
                    jdbc.execute("CREATE TABLE mp_leaf_compat(id BIGINT PRIMARY KEY)");
                    var segment=context.getBean(SegmentFeignClient.class);
                    when(segment.getSegmentId("mp-compat")).thenReturn(ServerResponseEntity.success(42001L));
                    var row=new LeafRow();
                    assertThat(context.getBean(SqlSessionTemplate.class).getMapper(LeafMapper.class).insert(row)).isEqualTo(1);
                    assertThat(row.getLeafId()).isEqualTo(42001L);
                    assertThat(jdbc.queryForObject("SELECT id FROM mp_leaf_compat",Long.class)).isEqualTo(42001L);
                    verify(segment,times(1)).getSegmentId("mp-compat");
                });
    }

    @Configuration(proxyBeanMethods=false)
    @Import(MybatisConfig.class)
    static class Beans {
        @Bean SegmentFeignClient segmentFeignClient() { return mock(SegmentFeignClient.class); }
        @Bean GeneratedKeyInterceptor generatedKeyInterceptor() { return new GeneratedKeyInterceptor(); }
    }

    public interface LeafMapper {
        @Insert("INSERT INTO mp_leaf_compat(id) VALUES(#{leafId})") int insert(LeafRow row);
    }
    public static class LeafRow extends BaseModel {
        @DistributedId("mp-compat") private Long leafId;
        public Long getLeafId() { return leafId; }
        public void setLeafId(Long value) { leafId=value; }
    }
}
