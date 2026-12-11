package com.runiverse.running_session;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class RunningSessionApplication {

    public static void main(String[] args) {
        SpringApplication.run(RunningSessionApplication.class, args);
    }

}
