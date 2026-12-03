package com.room209.semh.common.exception;

public class VersionConflictException extends BusinessException {
  private final String errorCode;

  public VersionConflictException(String errorCode, String message) {
    super(409, errorCode, message);
    this.errorCode = errorCode;
  }

  public String getErrorCode() {
    return errorCode;
  }
}
