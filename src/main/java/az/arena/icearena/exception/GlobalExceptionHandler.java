// File: src/main/java/az/arena/icearena/exception/GlobalExceptionHandler.java
package az.arena.icearena.exception;

import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@ControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleResourceNotFoundException(ResourceNotFoundException ex,
                                                                          HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), request);
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<ErrorResponse> handleBadRequestException(BadRequestException ex,
                                                                    HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), request);
    }

    @ExceptionHandler(TooManyRequestsException.class)
    public ResponseEntity<ErrorResponse> handleTooManyRequests(TooManyRequestsException ex,
                                                               HttpServletRequest request) {
        return build(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), request);
    }

    @ExceptionHandler({
            BadCredentialsException.class,
            InternalAuthenticationServiceException.class
    })
    public ResponseEntity<ErrorResponse> handleBadCredentialsException(Exception ex,
                                                                        HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "İstifadəçi adı və ya şifrə yanlışdır", request);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ErrorResponse> handleAuthenticationException(AuthenticationException ex,
                                                                        HttpServletRequest request) {
        String message = ex instanceof AuthenticationCredentialsNotFoundException
                ? "Sessiya bitib və ya giriş tələb olunur. Zəhmət olmasa yenidən daxil olun."
                : "İstifadəçi adı və ya şifrə yanlışdır";
        return build(HttpStatus.UNAUTHORIZED, message, request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDeniedException(AccessDeniedException ex,
                                                                      HttpServletRequest request) {
        String message = ex.getMessage() == null || "Access Denied".equalsIgnoreCase(ex.getMessage())
                ? "Bu əməliyyat üçün icazəniz yoxdur."
                : ex.getMessage();
        return build(HttpStatus.FORBIDDEN, message, request);
    }

    /**
     * Cavabda həm {@code message} (ilk xəta, frontend bunu göstərir), həm {@code errors} (sahə -> mesaj),
     * həm də geriyə uyğunluq üçün sahə adları ilə birbaşa açarlar qaytarılır.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidationExceptions(MethodArgumentNotValidException ex,
                                                                          HttpServletRequest request) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (ObjectError error : ex.getBindingResult().getAllErrors()) {
            String key = error instanceof FieldError fieldError ? fieldError.getField() : error.getObjectName();
            fieldErrors.putIfAbsent(key, error.getDefaultMessage());
        }
        String first = fieldErrors.values().stream().findFirst().orElse("Sorğudakı məlumatlar düzgün deyil.");

        Map<String, Object> body = new LinkedHashMap<>(fieldErrors);
        body.put("timestamp", LocalDateTime.now());
        body.put("status", HttpStatus.BAD_REQUEST.value());
        body.put("error", HttpStatus.BAD_REQUEST.getReasonPhrase());
        body.put("message", first);
        body.put("errors", fieldErrors);
        body.put("path", request.getRequestURI());
        return new ResponseEntity<>(body, HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class
    })
    public ResponseEntity<ErrorResponse> handleMalformedRequest(Exception ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "Sorğunun məzmunu və ya parametrləri düzgün deyil.", request);
    }

    /** Eyni anda iki dəyişiklik (məs. son bilet yeri üçün yarış): istifadəçi sorğunu təkrar etməlidir. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> handleOptimisticLock(OptimisticLockingFailureException ex,
                                                              HttpServletRequest request) {
        return build(HttpStatus.CONFLICT,
                "Məlumat eyni anda başqa əməliyyatla dəyişdirildi. Zəhmət olmasa yenidən cəhd edin.", request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleDataIntegrity(DataIntegrityViolationException ex,
                                                             HttpServletRequest request) {
        log.warn("Data integrity violation on {}: {}", request.getRequestURI(), ex.getMostSpecificCause().getMessage());
        return build(HttpStatus.CONFLICT,
                "Bu əməliyyat mövcud məlumatla toqquşur və ya başqa qeydlərə bağlıdır.", request);
    }

    /** 404/405/415 kimi Spring-in öz status kodlu xətaları 500-ə çevrilməsin. */
    @ExceptionHandler({
            NoResourceFoundException.class,
            HttpRequestMethodNotSupportedException.class,
            HttpMediaTypeNotSupportedException.class,
            HttpMediaTypeNotAcceptableException.class,
            ErrorResponseException.class
    })
    public ResponseEntity<ErrorResponse> handleFrameworkErrors(Exception ex, HttpServletRequest request) {
        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        if (ex instanceof org.springframework.web.ErrorResponse errorResponse) {
            HttpStatus resolved = HttpStatus.resolve(errorResponse.getStatusCode().value());
            if (resolved != null) {
                status = resolved;
            }
        }
        String message = switch (status) {
            case NOT_FOUND -> "Sorğulanan ünvan tapılmadı.";
            case METHOD_NOT_ALLOWED -> "Bu ünvan üçün bu HTTP metodu dəstəklənmir.";
            case UNSUPPORTED_MEDIA_TYPE -> "Sorğunun məzmun tipi dəstəklənmir.";
            default -> status.getReasonPhrase();
        };
        return build(status, message, request);
    }

    /** Gözlənilməyən xəta: təfərrüat yalnız log-a yazılır, istemciyə daxili mesaj verilmir. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGlobalException(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR,
                "Sistem xətası baş verdi. Bir az sonra yenidən cəhd edin.", request);
    }

    private ResponseEntity<ErrorResponse> build(HttpStatus status, String message, HttpServletRequest request) {
        ErrorResponse errorResponse = ErrorResponse.builder()
                .timestamp(LocalDateTime.now())
                .status(status.value())
                .error(status.getReasonPhrase())
                .message(message)
                .path(request.getRequestURI())
                .build();
        return new ResponseEntity<>(errorResponse, status);
    }
}
