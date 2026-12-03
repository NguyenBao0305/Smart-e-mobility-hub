package com.room209.semh.common.exception;

public class ResourceNotFoundException extends BusinessException {
  public ResourceNotFoundException(String message) {
    super(404, "NOT_FOUND", message);
  }
}
