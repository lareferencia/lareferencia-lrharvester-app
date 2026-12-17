package org.lareferencia.backend.api.v5;

import java.net.URI;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.lareferencia.core.task.ApplicationActionPolicyException;
import org.lareferencia.core.worker.validation.RuleConfigurationException;

@RestControllerAdvice(basePackages = "org.lareferencia.backend.api.v5")
public class ApiV5ExceptionHandler {
    @ExceptionHandler(ApplicationActionPolicyException.class)
    ResponseEntity<ProblemDetail> actionPolicy(ApplicationActionPolicyException exception) {
        HttpStatus status = switch (exception.getCode()) {
            case "ACTION_NOT_FOUND", "WORKER_CONFIGURATION_NOT_FOUND" -> HttpStatus.NOT_FOUND;
            case "ACTION_CONFIGURATION_INVALID" -> HttpStatus.UNPROCESSABLE_ENTITY;
            default -> HttpStatus.CONFLICT;
        };
        return ResponseEntity.status(status).contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(status, exception.getCode(), exception.getMessage()));
    }
    @ExceptionHandler(ApiV5Exception.class)
    ResponseEntity<ProblemDetail> apiException(ApiV5Exception exception) {
        return ResponseEntity.status(exception.getStatus()).contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(exception.getStatus(), exception.getCode(), exception.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> validation(MethodArgumentNotValidException exception) {
        ProblemDetail problem = problem(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR", "Request validation failed");
        problem.setProperty("violations", exception.getBindingResult().getFieldErrors().stream()
                .map(error -> java.util.Map.of("field", error.getField(), "message", error.getDefaultMessage())).toList());
        return ResponseEntity.unprocessableEntity().contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }

    @ExceptionHandler(jakarta.validation.ConstraintViolationException.class)
    ResponseEntity<ProblemDetail> constraintViolation(jakarta.validation.ConstraintViolationException exception) {
        ProblemDetail problem = problem(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR", "Request validation failed");
        problem.setProperty("violations", exception.getConstraintViolations().stream()
                .map(error -> java.util.Map.of("field", error.getPropertyPath().toString(), "message", error.getMessage())).toList());
        return ResponseEntity.unprocessableEntity().contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }

    @ExceptionHandler(RuleConfigurationException.class)
    ResponseEntity<ProblemDetail> ruleConfiguration(RuleConfigurationException exception) {
        ProblemDetail result = problem(HttpStatus.UNPROCESSABLE_ENTITY, exception.getCode(), exception.getMessage());
        result.setProperty("field", exception.getField());
        if (!exception.getParameters().isEmpty()) result.setProperty("parameters", exception.getParameters());
        return ResponseEntity.unprocessableEntity().contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON).body(result);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ProblemDetail> invalidArgument(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", exception.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<ProblemDetail> invalidState(IllegalStateException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(HttpStatus.CONFLICT, "STATE_CONFLICT", exception.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ProblemDetail> forbidden(AccessDeniedException exception) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "Access denied"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception exception) {
        return ResponseEntity.internalServerError().contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Unexpected server error"));
    }

    static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("urn:lareferencia:api:v5:" + code.toLowerCase()));
        problem.setTitle(code);
        problem.setProperty("code", code);
        problem.setProperty("traceId", UUID.randomUUID().toString());
        return problem;
    }
}
