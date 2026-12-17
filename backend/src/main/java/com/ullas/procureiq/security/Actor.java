package com.ullas.procureiq.security;

/** Who is acting, as the server established it from the bearer token. Never taken from a request body. */
public record Actor(String name, Role role) {

    public boolean is(Role... roles) {
        for (Role r : roles) {
            if (role == r) {
                return true;
            }
        }
        return false;
    }
}
