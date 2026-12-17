package com.ullas.procureiq.security;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokenRegistryTest {

    static SecurityProperties props(boolean allowDemo, SecurityProperties.User... users) {
        return new SecurityProperties(List.of(users), allowDemo, List.of("http://localhost:8080"));
    }

    @Test
    void findsTheUserForAToken() {
        TokenRegistry r = new TokenRegistry(props(true,
                new SecurityProperties.User("asha", Role.REQUESTER, "demo-asha-token"),
                new SecurityProperties.User("ravi", Role.FINANCE, "demo-ravi-token")));

        assertThat(r.find("demo-ravi-token")).contains(new Actor("ravi", Role.FINANCE));
        assertThat(r.find("demo-ravi-toke")).isEmpty();
        assertThat(r.find(null)).isEmpty();
        assertThat(r.demoUsers()).hasSize(2);
    }

    @Test
    void refusesDemoTokensWhenTheyAreNotAllowed() {
        assertThatThrownBy(() -> new TokenRegistry(props(false,
                new SecurityProperties.User("asha", Role.REQUESTER, "demo-asha-token"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Demo tokens");
    }

    @Test
    void realTokensAreNeverListed() {
        TokenRegistry r = new TokenRegistry(props(false,
                new SecurityProperties.User("asha", Role.REQUESTER, "f3b1c9e0a7d24b6e")));
        assertThat(r.demoUsers()).isEmpty();
        assertThat(r.find("f3b1c9e0a7d24b6e")).isPresent();
    }

    @Test
    void rejectsShortOrDuplicateTokens() {
        assertThatThrownBy(() -> new TokenRegistry(props(true,
                new SecurityProperties.User("asha", Role.REQUESTER, "short"))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new TokenRegistry(props(true,
                new SecurityProperties.User("asha", Role.REQUESTER, "demo-same-token"),
                new SecurityProperties.User("ravi", Role.FINANCE, "demo-same-token"))))
                .isInstanceOf(IllegalStateException.class);
    }
}
