package com.ullas.procureiq.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * @param users           name, role and bearer token per user; tokens come from environment variables
 * @param allowDemoTokens false in any shared deployment: startup then fails if a token starts with "demo-"
 * @param allowedOrigins  browser origins allowed to call /mcp (requests without an Origin header pass)
 */
@ConfigurationProperties(prefix = "procureiq.security")
public record SecurityProperties(
        @DefaultValue List<User> users,
        @DefaultValue("true") boolean allowDemoTokens,
        @DefaultValue({"http://localhost:8080", "http://localhost:5173"}) List<String> allowedOrigins) {

    public record User(String name, Role role, String token) {
    }
}
