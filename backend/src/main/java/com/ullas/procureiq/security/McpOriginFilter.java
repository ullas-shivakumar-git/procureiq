package com.ullas.procureiq.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * The MCP Streamable HTTP transport says servers must check the Origin header, so a web page the user
 * happens to open can't drive a local MCP server (DNS rebinding). Browsers always send Origin on such
 * requests; command-line clients such as Claude Code send none, and pass.
 */
public class McpOriginFilter extends OncePerRequestFilter {

    private final List<String> allowed;

    public McpOriginFilter(List<String> allowed) {
        this.allowed = allowed;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"/mcp".equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin != null && !allowed.contains(origin)) {
            Problems.write(response, HttpServletResponse.SC_FORBIDDEN, "forbidden-origin", "Origin not allowed",
                    "Origin " + origin + " may not call /mcp.");
            return;
        }
        chain.doFilter(request, response);
    }
}
