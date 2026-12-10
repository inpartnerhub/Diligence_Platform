package com.inpartnerhub.diligence.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void optimisticLockingFailureReturns409Conflict() {
        var problem = handler.handleOptimisticLocking(new OptimisticLockingFailureException("stale version"));

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(problem.getType()).isEqualTo(ProblemTypes.CONFLICT);
        assertThat(problem.getDetail()).contains("modified by another request");
    }

    @Test
    void dataIntegrityViolationReturns409AndSanitizesPostgresDetail() {
        var pgMessage = "ERROR: duplicate key value violates unique constraint \"usr_user_email_uq\"\n"
                + "  Detail: Key (email)=(alice@example.com) already exists.";
        var ex = new DataIntegrityViolationException("could not execute statement", new RuntimeException(pgMessage));

        var sanitized = GlobalExceptionHandler.sanitizeConstraintMessage(ex.getMostSpecificCause().getMessage());
        assertThat(sanitized)
                .contains("usr_user_email_uq")
                .doesNotContain("alice@example.com")
                .doesNotContain("Detail:");

        var problem = handler.handleDataIntegrity(ex);
        assertThat(problem.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(problem.getType()).isEqualTo(ProblemTypes.CONFLICT);
    }
}
