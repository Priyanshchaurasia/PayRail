package com.payrail;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Entry point. @EnableScheduling turns on @Scheduled jobs, which we use later
 * for webhook retries and reconciliation.
 */
@SpringBootApplication
@EnableScheduling
public class PayRailApplication {

    public static void main(String[] args) {
        // Payments systems keep all times in UTC; also avoids OS timezone names
        // (like "Asia/Calcutta") that PostgreSQL rejects.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(PayRailApplication.class, args);
    }
}
