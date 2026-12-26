package com.lumem.hgest.web.error;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiErrorBody> api(ApiException e) {
        return respond(e.getCode(), e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorBody> invalid(MethodArgumentNotValidException e) {
        String unreadable = e.getBindingResult().getFieldErrors().stream()
                .filter(FieldError::isBindingFailure)
                .map(FieldError::getField)
                .collect(Collectors.joining(", "));
        if (!unreadable.isEmpty())
            return respond(ErrorCode.BAD_PARAMETER, "invalid value for: " + unreadable);

        String fields = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + " " + f.getDefaultMessage())
                .collect(Collectors.joining(", "));
        return respond(ErrorCode.VALIDATION_FAILED, fields.isEmpty() ? null : "invalid request: " + fields);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiErrorBody> invalidMethod(HandlerMethodValidationException e) {
        return respond(ErrorCode.VALIDATION_FAILED, null);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorBody> unreadable(HttpMessageNotReadableException e) {
        return respond(ErrorCode.MALFORMED_BODY, null);
    }

    @ExceptionHandler({
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class
    })
    public ResponseEntity<ApiErrorBody> badParameter(Exception e) {
        return respond(ErrorCode.BAD_PARAMETER, e.getMessage());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorBody> method(HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(405).body(new ApiErrorBody("METHOD_NOT_ALLOWED", e.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorBody> denied(AccessDeniedException e) {
        return respond(ErrorCode.FORBIDDEN, null);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiErrorBody> tooLarge(MaxUploadSizeExceededException e) {
        return respond(ErrorCode.PHOTO_TOO_LARGE, null);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorBody> integrity(DataIntegrityViolationException e) {
        log.warn("data integrity violation", e);
        return respond(ErrorCode.CONFLICT, null);
    }

    private static ResponseEntity<ApiErrorBody> respond(ErrorCode code, String message) {
        return ResponseEntity.status(code.getStatus()).body(ApiErrorBody.of(code, message));
    }
}
