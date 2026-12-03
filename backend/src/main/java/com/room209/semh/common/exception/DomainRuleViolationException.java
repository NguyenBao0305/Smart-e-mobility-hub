package com.room209.semh.common.exception;

public class DomainRuleViolationException extends BusinessException {
  private final String errorCode;

  public DomainRuleViolationException(String errorCode, String message) {
    super(409, errorCode, message);
    this.errorCode = errorCode;
  }

  public String getErrorCode() {
    return errorCode;
  }
}
