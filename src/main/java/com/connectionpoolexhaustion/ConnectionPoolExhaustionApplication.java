package com.connectionpoolexhaustion;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
public class ConnectionPoolExhaustionApplication {

    public static void main(String[] args) {
        SpringApplication.run(ConnectionPoolExhaustionApplication.class, args);
    }

}
