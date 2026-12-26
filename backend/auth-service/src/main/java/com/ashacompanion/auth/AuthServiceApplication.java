package com.ashacompanion.auth;

import com.ashacompanion.entity.User;
import com.ashacompanion.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@SpringBootApplication(scanBasePackages = "com.ashacompanion")
@EntityScan(basePackages = "com.ashacompanion.entity")
@EnableJpaRepositories(basePackages = "com.ashacompanion.repository")
public class AuthServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AuthServiceApplication.class, args);
    }

    @Bean
    public CommandLineRunner initDatabase(UserRepository userRepository,
                                          BCryptPasswordEncoder passwordEncoder,
                                          @Value("${app.seed.admin.password:}") String initialAdminPassword) {
        return args -> {
            if (!userRepository.existsByUsername("admin")) {
                if (initialAdminPassword == null || initialAdminPassword.isBlank() || initialAdminPassword.length() < 12) {
                    throw new IllegalStateException(
                            "INITIAL_ADMIN_PASSWORD must be set (minimum 12 characters) to bootstrap the initial admin user."
                    );
                }
                User admin = new User(
                        "Administrator",
                        "admin",
                        passwordEncoder.encode(initialAdminPassword),
                        "ADMIN",
                        null
                );
                admin.setStatus("active");
                // The bootstrap password came from the environment; force a
                // change at first login (Phase 3.23).
                admin.setMustChangePassword(true);
                userRepository.save(admin);
                System.out.println("Initial admin user created from environment configuration.");
            }
        };
    }
}
