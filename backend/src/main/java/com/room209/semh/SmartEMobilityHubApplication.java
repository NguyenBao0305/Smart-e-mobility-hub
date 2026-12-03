package com.room209.semh;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class SmartEMobilityHubApplication {

    public static void main(String[] args) {
        SpringApplication.run(SmartEMobilityHubApplication.class, args);
    }
}