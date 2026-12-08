package com.hrrag;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 应用启动类。
 *
 * <p>技术栈：Spring Boot 3 + Spring AI + MyBatis-Plus + MySQL + Qdrant。</p>
 *
 * @author 毕业设计
 */
@EnableAsync
@EnableScheduling
@ConfigurationPropertiesScan("com.hrrag.config")
@MapperScan("com.hrrag.mapper")
@SpringBootApplication
public class HrRagApplication {

    public static void main(String[] args) {
        SpringApplication.run(HrRagApplication.class, args);
    }
}
