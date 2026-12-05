package com.tomtoeic;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import com.tomtoeic.auth.AuthProperties;

@SpringBootApplication
@EnableConfigurationProperties(AuthProperties.class)
public class BackendApplication {
    public static void main(String[] args) { SpringApplication.run(BackendApplication.class, args); }
}
