package ai.mobiuslab.api;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.MobiusException;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Maps exceptions to the uniform error body {@code {code, message, traceId}}. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** Uniform API error body. */
    public record ErrorBody(String code, String message, String traceId) {
    }

    /** MobiusException → HTTP status of its ErrorCode. */
    @ExceptionHandler(MobiusException.class)
    public ResponseEntity<ErrorBody> mobius(MobiusException e) {
        int status = e.code().httpStatus();
        if (status >= 500) {
            log.error("request failed: {}", e.getMessage(), e);
        } else {
            log.debug("request rejected: {}", e.getMessage());
        }
        return body(status, e.code().name(), e.getMessage());
    }

    /** Bean-validation and binding errors → 400. */
    @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class,
            MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class, IllegalArgumentException.class})
    public ResponseEntity<ErrorBody> validation(Exception e) {
        log.debug("invalid request: {}", e.getMessage());
        return body(400, ErrorCode.VALIDATION.name(), e.getMessage());
    }

    /** Missing headers (e.g. X-Conversation-Token) → 403 for the token header, 400 otherwise. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ErrorBody> missingHeader(MissingRequestHeaderException e) {
        if (TaskController.TOKEN_HEADER.equalsIgnoreCase(e.getHeaderName())) {
            return body(403, ErrorCode.FORBIDDEN.name(), "a user conversation token is required");
        }
        return body(400, ErrorCode.VALIDATION.name(), e.getMessage());
    }

    /** Client went away during streaming; nothing to send. */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public void clientGone(AsyncRequestNotUsableException e) {
        log.debug("client disconnected: {}", e.getMessage());
    }

    /** Anything else → 500, logged at ERROR. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorBody> other(Exception e) {
        log.error("unhandled API error", e);
        return body(500, ErrorCode.INTERNAL.name(), "internal error");
    }

    private static ResponseEntity<ErrorBody> body(int status, String code, String message) {
        String traceId = MDC.get("traceId");
        return ResponseEntity.status(status)
                .body(new ErrorBody(code, message, traceId != null ? traceId : Ids.newId("trc")));
    }
}
