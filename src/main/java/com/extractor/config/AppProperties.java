package com.extractor.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Binds the "app.*" namespace from application.yml.
 * Secrets (API keys, DB URIs) are intentionally absent — those come from env vars only.
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        String inputDir,
        String processedDir,
        String failedDir,
        Claude claude
) {
    public record Claude(String model, int maxTokens) {}
}
