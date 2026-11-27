package io.github.pptobijas.torexitnodes;

import java.time.InstantSource;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class TorExitNodesApplication {

    public static void main(String[] args) {
        SpringApplication.run(TorExitNodesApplication.class, args);
    }

    @Bean
    InstantSource instantSource() {
        return InstantSource.system();
    }
}
