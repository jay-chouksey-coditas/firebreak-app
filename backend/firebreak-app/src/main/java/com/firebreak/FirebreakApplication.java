package com.firebreak;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Starts Firebreak. This is the only place that knows about every module.
 */
@SpringBootApplication
public class FirebreakApplication {

    public static void main(String[] args) {
        SpringApplication.run(FirebreakApplication.class, args);
    }
}
