package com.room209.semh.common.exception;

public class ResourceConflictException extends BusinessException {
  public ResourceConflictException(String code, String message) {
    super(409, code, message);
  }
}
