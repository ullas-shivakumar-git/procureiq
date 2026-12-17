package com.ullas.procureiq.security;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Feeds the UI's "Acting as" menu. Lists users only while every token is a demo token. */
@RestController
@Tag(name = "Demo")
public class DemoUsersController {

    private final TokenRegistry tokens;

    public DemoUsersController(TokenRegistry tokens) {
        this.tokens = tokens;
    }

    @GetMapping("/api/demo/users")
    @Operation(summary = "Demo users and their tokens (empty when real tokens are configured)")
    public List<SecurityProperties.User> users() {
        return tokens.demoUsers();
    }
}
