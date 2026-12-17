package com.ullas.procureiq.security;

import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/** RFC 7807 bodies for errors raised in filters, before Spring MVC's exception handlers can run. */
final class Problems {

    static final String TYPE_BASE = "https://procureiq.dev/problems/";

    private Problems() {
    }

    static void write(HttpServletResponse response, int status, String type, String title, String detail) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"type\":\"%s%s\",\"title\":\"%s\",\"status\":%d,\"detail\":\"%s\"}"
                .formatted(TYPE_BASE, type, title, status, detail.replace("\\", "\\\\").replace("\"", "\\\"")));
    }
}
