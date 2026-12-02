package com.example.duty;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 值班通知系统后端入口。
 */
@SpringBootApplication
@EnableScheduling
public class DutyApplication {

    public static void main(String[] args) {
        SpringApplication.run(DutyApplication.class, args);
    }
}
