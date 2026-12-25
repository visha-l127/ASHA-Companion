package com.ashacompanion.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;

@SpringBootApplication
public class ApiGatewayApplication {

	public static void main(String[] args) {
		SpringApplication.run(ApiGatewayApplication.class, args);
	}

	@Bean
	public WebMvcConfigurer corsConfigurer(@Value("${cors.allowed-origins:}") String allowedOriginsProperty) {
		String[] origins = Arrays.stream(allowedOriginsProperty.split(","))
				.map(String::trim)
				.map(s -> s.endsWith("/") ? s.substring(0, s.length() - 1) : s)
				.filter(s -> !s.isEmpty())
				.toArray(String[]::new);

		if (origins.length == 0) {
			throw new IllegalStateException("CORS_ALLOWED_ORIGINS must define at least one explicit origin.");
		}
		for (String origin : origins) {
			if ("*".equals(origin) || origin.contains("*")) {
				throw new IllegalStateException("Wildcard CORS origins are not permitted in api-gateway configuration.");
			}
		}

		return new WebMvcConfigurer() {
			@Override
			public void addCorsMappings(CorsRegistry registry) {
				registry.addMapping("/**")
						.allowedOrigins(origins)
						.allowedMethods("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS")
						.allowedHeaders("Authorization", "Content-Type", "Accept", "Origin", "X-Requested-With")
						.allowCredentials(true)
						.maxAge(3600);
			}
		};
	}
}
