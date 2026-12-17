package com.ullas.procureiq.security;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.header.writers.frameoptions.XFrameOptionsHeaderWriter;

/**
 * Stateless bearer-token security. /api/** and /mcp need a valid token; the UI, OpenAPI docs and the
 * demo-users list don't. Who may approve what is NOT decided here but in
 * PurchaseRequestService.transition(), so the REST API, MCP and any future entry point get the same rules.
 */
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, TokenRegistry tokens, SecurityProperties props)
            throws Exception {
        http
                // No cookies or sessions: every request carries its token, so there is no CSRF to defend.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                // The H2 console (off unless PROCUREIQ_H2_CONSOLE=true) renders in frames.
                .headers(h -> h.addHeaderWriter(new XFrameOptionsHeaderWriter(XFrameOptionsHeaderWriter.XFrameOptionsMode.SAMEORIGIN)))
                .addFilterBefore(new McpOriginFilter(props.allowedOrigins()), AnonymousAuthenticationFilter.class)
                .addFilterBefore(new BearerTokenFilter(tokens), AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/demo/users").permitAll()
                        .requestMatchers("/api/**", "/mcp").authenticated()
                        .anyRequest().permitAll())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> Problems.write(res, HttpServletResponse.SC_UNAUTHORIZED,
                                "unauthorized", "Sign-in required", "Send a valid token as 'Authorization: Bearer <token>'."))
                        .accessDeniedHandler((req, res, ex) -> Problems.write(res, HttpServletResponse.SC_FORBIDDEN,
                                "forbidden", "Not allowed", ex.getMessage())));
        return http.build();
    }
}
