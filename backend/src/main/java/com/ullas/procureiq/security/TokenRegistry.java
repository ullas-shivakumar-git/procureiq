package com.ullas.procureiq.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Maps bearer tokens to users. A stand-in for an identity provider: Keycloak or any OIDC issuer can
 * replace this class and the filter without touching the approval rules, which only see an {@link Actor}.
 */
@Component
public class TokenRegistry {

    private static final Logger log = LoggerFactory.getLogger(TokenRegistry.class);
    static final String DEMO_PREFIX = "demo-";

    private final Map<String, Actor> byToken = new HashMap<>();
    private final List<SecurityProperties.User> users;
    private final boolean demo;

    public TokenRegistry(SecurityProperties props) {
        this.users = props.users();
        boolean anyDemo = false;
        for (SecurityProperties.User u : props.users()) {
            if (u.name() == null || u.name().isBlank() || u.role() == null || u.token() == null || u.token().length() < 8) {
                throw new IllegalStateException("procureiq.security.users: every user needs a name, a role and a token of 8+ characters");
            }
            if (byToken.put(u.token(), new Actor(u.name(), u.role())) != null) {
                throw new IllegalStateException("procureiq.security.users: two users share a token");
            }
            anyDemo |= u.token().startsWith(DEMO_PREFIX);
        }
        if (anyDemo && !props.allowDemoTokens()) {
            throw new IllegalStateException("Demo tokens (demo-...) are configured but procureiq.security.allow-demo-tokens=false. "
                    + "Set PROCUREIQ_TOKEN_* environment variables to real secrets.");
        }
        this.demo = anyDemo;
        if (anyDemo) {
            log.warn("Using demo bearer tokens: fine on a laptop, never in a shared deployment");
        }
    }

    public Optional<Actor> find(String token) {
        if (token == null) {
            return Optional.empty();
        }
        // Compare in constant time so response timing doesn't leak how much of a token matched.
        byte[] given = token.getBytes(StandardCharsets.UTF_8);
        for (var e : byToken.entrySet()) {
            if (MessageDigest.isEqual(given, e.getKey().getBytes(StandardCharsets.UTF_8))) {
                return Optional.of(e.getValue());
            }
        }
        return Optional.empty();
    }

    /** Demo users with their tokens, for the UI's "Acting as" menu. Empty unless every token is a demo token. */
    public List<SecurityProperties.User> demoUsers() {
        return demo && users.stream().allMatch(u -> u.token().startsWith(DEMO_PREFIX)) ? users : List.of();
    }
}
