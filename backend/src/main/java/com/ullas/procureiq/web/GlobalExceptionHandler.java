package com.ullas.procureiq.web;

import com.ullas.procureiq.policy.EmbeddingException;
import com.ullas.procureiq.policy.PolicySearchDisabledException;
import com.ullas.procureiq.service.IncompleteIntakeException;
import com.ullas.procureiq.service.NotFoundException;
import com.ullas.procureiq.service.StaleVersionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.net.URI;

/**
 * Every error is an RFC 7807 ProblemDetail with a stable "type" URI, so an agent calling the API can
 * branch on type instead of parsing messages. Bean-validation failures (400) come from the
 * ResponseEntityExceptionHandler base class in the same format.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String TYPE_BASE = "https://procureiq.dev/problems/";

    @ExceptionHandler(NotFoundException.class)
    ProblemDetail notFound(NotFoundException e) {
        log.info("404: {}", e.getMessage());
        return problem(HttpStatus.NOT_FOUND, "not-found", "Not found", e.getMessage());
    }

    @ExceptionHandler(StaleVersionException.class)
    ProblemDetail stale(StaleVersionException e) {
        ProblemDetail p = problem(HttpStatus.CONFLICT, "stale-version", "Someone else updated this request", e.getMessage());
        p.setProperty("currentVersion", e.getCurrentVersion());
        return p;
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    ProblemDetail optimisticLock(ObjectOptimisticLockingFailureException e) {
        log.warn("409: lost an optimistic-lock race (@Version check in the UPDATE matched no row)");
        return problem(HttpStatus.CONFLICT, "stale-version", "Someone else updated this request",
                "The request changed while you were acting on it. Refresh and try again.");
    }

    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail illegalTransition(IllegalStateException e) {
        log.warn("409: {}", e.getMessage());
        return problem(HttpStatus.CONFLICT, "invalid-transition", "Action not allowed in the current status", e.getMessage());
    }

    @ExceptionHandler(IncompleteIntakeException.class)
    ProblemDetail incomplete(IncompleteIntakeException e) {
        log.info("422: {}", e.getMessage());
        ProblemDetail p = problem(HttpStatus.UNPROCESSABLE_CONTENT, "incomplete-intake", "Request is missing details", e.getMessage());
        p.setProperty("missingFields", e.getMissingFields());
        return p;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        log.info("400: {}", e.getMessage());
        return problem(HttpStatus.BAD_REQUEST, "bad-request", "Bad request", e.getMessage());
    }

    /** Thrown by the approval rules in the service layer; without this the catch-all below would make it a 500. */
    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail forbidden(AccessDeniedException e) {
        return problem(HttpStatus.FORBIDDEN, "forbidden", "Not allowed", e.getMessage());
    }

    @ExceptionHandler(AuthenticationCredentialsNotFoundException.class)
    ProblemDetail unauthorized(AuthenticationCredentialsNotFoundException e) {
        return problem(HttpStatus.UNAUTHORIZED, "unauthorized", "Sign-in required", e.getMessage());
    }

    @ExceptionHandler(PolicySearchDisabledException.class)
    ProblemDetail policySearchDisabled(PolicySearchDisabledException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "policy-search-disabled", "Policy search is off", e.getMessage());
    }

    @ExceptionHandler(EmbeddingException.class)
    ProblemDetail embeddingUnavailable(EmbeddingException e) {
        log.warn("503: {}", e.getMessage());
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "embedding-unavailable", "Policy search is unavailable",
                "The embedding model did not answer. Check that Ollama is running with nomic-embed-text pulled.");
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        log.error("Unhandled error", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "internal", "Unexpected error", "Something went wrong. Check the server log.");
    }

    private static ProblemDetail problem(HttpStatus status, String type, String title, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setType(URI.create(TYPE_BASE + type));
        p.setTitle(title);
        return p;
    }
}
