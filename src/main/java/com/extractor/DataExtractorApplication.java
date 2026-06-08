package com.extractor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan  // discovers AppProperties without explicit @EnableConfigurationProperties
public class DataExtractorApplication {

    public static void main(String[] args) {
        // Exit the JVM when the batch job finishes — this is a one-shot batch process,
        // not a long-running service.
        System.exit(SpringApplication.exit(SpringApplication.run(DataExtractorApplication.class, args)));
    }
}
