package com.ashacompanion.config;

import com.ashacompanion.security.InternalServiceAuthFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;

@Configuration
public class RestTemplateConfig {

    @Bean
    @LoadBalanced
    public RestTemplate restTemplate(@Value("${internal.service.key}") String internalServiceKey) {
        if (internalServiceKey == null || internalServiceKey.isBlank()
                || internalServiceKey.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("INTERNAL_SERVICE_KEY must be set and at least 32 bytes long.");
        }
        RestTemplate restTemplate = new RestTemplate();
        restTemplate.getInterceptors().add((request, body, execution) -> {
            String path = request.getURI().getPath();
            if (path != null && path.startsWith("/internal/")) {
                request.getHeaders().set(InternalServiceAuthFilter.HEADER_NAME, internalServiceKey);
            }
            return execution.execute(request, body);
        });
        return restTemplate;
    }
}
