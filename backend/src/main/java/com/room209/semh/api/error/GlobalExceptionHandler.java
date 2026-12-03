package com.room209.semh.api.error;

import com.room209.semh.api.dto.common.ErrorResponse;
import com.room209.semh.common.exception.BusinessException;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.dao.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice
public class GlobalExceptionHandler {
  @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
  public ResponseEntity<ErrorResponse> status(org.springframework.web.server.ResponseStatusException e, jakarta.servlet.http.HttpServletRequest r) {
    var status = e.getStatusCode().value();
    return error(status, "REQUEST_FAILED", e.getReason() == null ? "Yêu cầu không thành công" : e.getReason(), Map.of(), r);
  }

  @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
  public ResponseEntity<ErrorResponse> denied(Exception e, jakarta.servlet.http.HttpServletRequest r) {
    return error(403, "FORBIDDEN", "Không có quyền thực hiện thao tác", Map.of(), r);
  }
  @ExceptionHandler(BusinessException.class)
  public ResponseEntity<ErrorResponse> business(
      BusinessException e, jakarta.servlet.http.HttpServletRequest r) {
    return error(e.status(), e.code(), e.getMessage(), Map.of(), r);
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<ErrorResponse> validation(
      MethodArgumentNotValidException e, jakarta.servlet.http.HttpServletRequest r) {
    Map<String, String> fields = new LinkedHashMap<>();
    e.getBindingResult()
        .getFieldErrors()
        .forEach(f -> fields.put(f.getField(), f.getDefaultMessage()));
    return error(400, "VALIDATION_FAILED", "Đầu vào không hợp lệ", fields, r);
  }

  @ExceptionHandler({
    org.springframework.http.converter.HttpMessageNotReadableException.class,
    org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
    IllegalArgumentException.class
  })
  public ResponseEntity<ErrorResponse> input(
      Exception e, jakarta.servlet.http.HttpServletRequest r) {
    return error(400, "INVALID_INPUT", "Sai định dạng dữ liệu", Map.of(), r);
  }

  @ExceptionHandler({DataIntegrityViolationException.class, ConcurrencyFailureException.class})
  public ResponseEntity<ErrorResponse> conflict(
      Exception e, jakarta.servlet.http.HttpServletRequest r) {
    return error(409, "RESOURCE_CONFLICT", "Tài nguyên hoặc version đã thay đổi", Map.of(), r);
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ErrorResponse> unexpected(
      Exception e, jakarta.servlet.http.HttpServletRequest r) {
    org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed: {}", r.getRequestURI(), e);
    return error(500, "INTERNAL_ERROR", "Không xử lý được yêu cầu", Map.of(), r);
  }

  private ResponseEntity<ErrorResponse> error(
      int status,
      String code,
      String message,
      Map<String, String> fields,
      jakarta.servlet.http.HttpServletRequest r) {
    return ResponseEntity.status(status)
        .body(
            new ErrorResponse(
                code,
                message,
                fields,
                r.getRequestURI(),
                OffsetDateTime.now(),
                UUID.randomUUID().toString()));
  }
}
