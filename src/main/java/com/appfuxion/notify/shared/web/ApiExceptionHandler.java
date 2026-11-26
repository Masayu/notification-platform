package com.appfuxion.notify.shared.web;

import com.appfuxion.notify.campaign.streaming.InvalidCsvException;
import com.appfuxion.notify.shared.domain.InvalidValueException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static ResponseEntity<Map<String, String>> body(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(Map.of("code", code, "message", message == null ? "" : message));
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, String>> api(ApiException e) {
        return body(e.status(), e.code(), e.getMessage());
    }

    @ExceptionHandler(InvalidCsvException.class)
    ResponseEntity<Map<String, String>> csv(InvalidCsvException e) {
        return body(HttpStatus.BAD_REQUEST, "INVALID_CSV", e.getMessage());
    }

    @ExceptionHandler(InvalidValueException.class)
    ResponseEntity<Map<String, String>> value(InvalidValueException e) {
        return body(HttpStatus.BAD_REQUEST, "INVALID_VALUE", e.getMessage());
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, MissingServletRequestPartException.class,
            HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<Map<String, String>> validation(Exception e) {
        return body(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request is malformed or missing required fields");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, String>> tooLarge(MaxUploadSizeExceededException e) {
        return body(HttpStatus.PAYLOAD_TOO_LARGE, "UPLOAD_TOO_LARGE", "CSV upload exceeds the size limit");
    }
}
