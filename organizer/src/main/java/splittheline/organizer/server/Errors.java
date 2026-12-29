package splittheline.organizer.server;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Gives every failure a stable code. Nothing about the inside of the server gets out. */
@RestControllerAdvice
class Errors {
    private static final Logger LOG = LoggerFactory.getLogger(Errors.class);

    record Error(String code, String reason, String message) {}

    @ExceptionHandler
    ResponseEntity<Error> refused(Refusal refusal) {
        return ResponseEntity.status(refusal.code().status).body(
                new Error(refusal.code().name(), refusal.reason(), refusal.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class, ServletRequestBindingException.class,
            HttpMediaTypeNotSupportedException.class, HttpMediaTypeNotAcceptableException.class})
    ResponseEntity<Error> unreadable(Exception e) {
        return answer(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "this is not what the request takes");
    }

    @ExceptionHandler
    ResponseEntity<Error> wrongMethod(HttpRequestMethodNotSupportedException e) {
        return answer(HttpStatus.METHOD_NOT_ALLOWED, "INVALID_REQUEST",
                "this address does not take this method");
    }

    @ExceptionHandler
    ResponseEntity<Error> nothingHere(NoResourceFoundException e) {
        return answer(HttpStatus.NOT_FOUND, "NOT_FOUND", "there is nothing here");
    }

    @ExceptionHandler
    ResponseEntity<Error> unexpected(Exception e) {
        LOG.error("a request failed", e);
        return answer(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_FAILURE", "the server has failed");
    }

    private static ResponseEntity<Error> answer(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new Error(code, null, message));
    }
}
