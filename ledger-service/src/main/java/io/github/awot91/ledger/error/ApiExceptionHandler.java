package io.github.awot91.ledger.error;

import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Bad input (400) is already handled by Spring; see spring.mvc.problemdetails in application.yaml. */
@RestControllerAdvice
class ApiExceptionHandler {

    @ExceptionHandler
    ProblemDetail refused(LedgerException refusal) {
        return Problems.describe(refusal);
    }

    /**
     * We waited too long for a lock or a database connection. The transaction rolled back, idempotency key included,
     * so nothing happened and the same request can safely be sent again.
     */
    @ExceptionHandler({PessimisticLockingFailureException.class, CannotCreateTransactionException.class})
    ResponseEntity<ProblemDetail> busy() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                        "The ledger is busy. Nothing was changed; retry with the same Idempotency-Key."));
    }
}
