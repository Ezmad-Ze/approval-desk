package dev.approvaldesk;

import java.nio.charset.StandardCharsets;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
class ApiSecurity {
    @Bean
    SecurityFilterChain api(HttpSecurity http) throws Exception {
        return http
                // The API consumes JSON only for writes, and grants no cross-origin browser access.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.POST, "/api/requests").hasRole("REQUESTER")
                        .requestMatchers(HttpMethod.POST, "/api/requests/*/decision").hasRole("APPROVER")
                        .requestMatchers(HttpMethod.GET, "/api/requests", "/api/requests/*")
                            .hasAnyRole("REQUESTER", "APPROVER")
                        .anyRequest().denyAll())
                .httpBasic(Customizer.withDefaults())
                .build();
    }

    @Bean
    UserDetailsService users(
            @Value("${APPROVAL_DESK_REQUESTER_PASSWORD}") String requesterPassword,
            @Value("${APPROVAL_DESK_APPROVER_PASSWORD}") String approverPassword) {
        checkPassword(requesterPassword);
        checkPassword(approverPassword);
        if (requesterPassword.equals(approverPassword)) {
            throw new IllegalStateException("Requester and approver passwords must differ.");
        }
        var encoder = new BCryptPasswordEncoder();
        return new InMemoryUserDetailsManager(
                User.withUsername("requester").password("{bcrypt}" + encoder.encode(requesterPassword))
                        .roles("REQUESTER").build(),
                User.withUsername("approver").password("{bcrypt}" + encoder.encode(approverPassword))
                        .roles("APPROVER").build());
    }

    private static void checkPassword(String password) {
        if (password.isBlank() || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Role passwords must be at least 12 characters and at most 72 UTF-8 bytes.");
        }
    }
}
