package com.ccms;

import com.ccms.config.CcmsProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(CcmsProperties.class)
public class CcmsBackendApplication {
    public static void main(String[] args) {
        SpringApplication.run(CcmsBackendApplication.class, args);
    }
}
