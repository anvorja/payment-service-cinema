package co.cinemaplus.payments.api;

import co.cinemaplus.payments.model.exceptions.DomainException;
import co.cinemaplus.payments.model.exceptions.GatewayUnavailableException;
import co.cinemaplus.payments.model.exceptions.InvalidNotificationException;
import co.cinemaplus.payments.model.exceptions.InvalidRechargeException;
import co.cinemaplus.payments.model.exceptions.PaymentNotFoundException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** El único lugar que convierte errores en respuestas. "detail" es el campo que leen los clientes actuales. */
@RestControllerAdvice
public class ErrorHandler {
    private static final Logger log = LoggerFactory.getLogger(ErrorHandler.class);
    static final Map<String, HttpStatus> STATUS_BY_CODE = Map.of(
            PaymentNotFoundException.CODE, HttpStatus.NOT_FOUND,
            InvalidNotificationException.CODE, HttpStatus.UNAUTHORIZED,
            InvalidRechargeException.CODE, HttpStatus.UNPROCESSABLE_CONTENT,
            GatewayUnavailableException.CODE, HttpStatus.SERVICE_UNAVAILABLE);

    @ExceptionHandler
    public ResponseEntity<ErrorBody> onDomainError(DomainException error) {
        log.warn("Petición rechazada: {}", error.getCode());
        return respond(STATUS_BY_CODE.get(error.getCode()), new ErrorBody(error.getCode(), error.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
        ServletRequestBindingException.class})
    public ResponseEntity<ErrorBody> onInvalidRequest() {
        return respond(HttpStatus.UNPROCESSABLE_CONTENT, new ErrorBody("INVALID_REQUEST", "Petición inválida"));
    }

    @ExceptionHandler({ErrorResponseException.class, NoResourceFoundException.class})
    public ResponseEntity<ErrorBody> onHttpError(Exception error) {
        final HttpStatus status = error instanceof ErrorResponseException http
                ? HttpStatus.valueOf(http.getStatusCode().value()) : HttpStatus.NOT_FOUND;
        return respond(status, new ErrorBody("INVALID_REQUEST", status.getReasonPhrase()));
    }

    @ExceptionHandler
    public ResponseEntity<ErrorBody> onUnexpectedError(Exception error) {
        log.error("Error inesperado", error);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, new ErrorBody("INTERNAL_ERROR", "Error interno. Intenta de nuevo."));
    }

    private static ResponseEntity<ErrorBody> respond(HttpStatus status, ErrorBody body) {
        return ResponseEntity.status(status).body(body);
    }

    public record ErrorBody(String code, String detail) { }
}
