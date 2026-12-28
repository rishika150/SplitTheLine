package splittheline.server.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import splittheline.simulator.SimulatorException;
import splittheline.simulator.SimulatorException.Code;

/** Gives every failure a stable code. Nothing about the inside of the server gets out. */
@RestControllerAdvice
class ApiErrors {
    private static final Logger LOG = LoggerFactory.getLogger(ApiErrors.class);

    @ExceptionHandler
    ResponseEntity<ApiError> refused(SimulatorException e) {
        HttpStatus status = switch (e.code()) {
            case INVALID_REQUEST, UNSUPPORTED_OPERATION -> HttpStatus.BAD_REQUEST;
            case RUN_ACCESS_DENIED -> HttpStatus.FORBIDDEN;
            case UNKNOWN_RUN -> HttpStatus.NOT_FOUND;
            case STALE_COMMAND, COMMAND_ID_CONFLICT, ACTION_NOT_POSSIBLE, WRONG_RUN_STATE ->
                    HttpStatus.CONFLICT;
            case RUN_EXPIRED -> HttpStatus.GONE;
            case LIMIT_REACHED -> HttpStatus.TOO_MANY_REQUESTS;
            case INTERNAL_FAILURE -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
        return answer(status, e.code().name(), e.reason(), e.getMessage());
    }

    @ExceptionHandler
    ResponseEntity<ApiError> unreadable(HttpMessageNotReadableException e) {
        return answer(HttpStatus.BAD_REQUEST, Code.INVALID_REQUEST.name(), null,
                "the body is not what this request takes");
    }

    @ExceptionHandler
    ResponseEntity<ApiError> mismatched(MethodArgumentTypeMismatchException e) {
        return answer(HttpStatus.BAD_REQUEST, Code.INVALID_REQUEST.name(), null,
                "a parameter has the wrong type");
    }

    @ExceptionHandler
    ResponseEntity<ApiError> wrongMethod(HttpRequestMethodNotSupportedException e) {
        return answer(HttpStatus.METHOD_NOT_ALLOWED, Code.UNSUPPORTED_OPERATION.name(), null,
                "this address does not take this method");
    }

    @ExceptionHandler
    ResponseEntity<ApiError> wrongType(HttpMediaTypeNotSupportedException e) {
        return answer(HttpStatus.UNSUPPORTED_MEDIA_TYPE, Code.INVALID_REQUEST.name(), null,
                "a body has to be JSON");
    }

    @ExceptionHandler
    ResponseEntity<ApiError> nothingHere(NoResourceFoundException e) {
        return answer(HttpStatus.NOT_FOUND, "NOT_FOUND", null, "there is nothing here");
    }

    @ExceptionHandler
    ResponseEntity<ApiError> unexpected(Exception e) {
        LOG.error("a request failed", e);
        return answer(HttpStatus.INTERNAL_SERVER_ERROR, Code.INTERNAL_FAILURE.name(), null,
                "the server has failed");
    }

    private static ResponseEntity<ApiError> answer(
            HttpStatus status, String code, String reason, String message) {
        return ResponseEntity.status(status).body(new ApiError(code, reason, message));
    }
}
