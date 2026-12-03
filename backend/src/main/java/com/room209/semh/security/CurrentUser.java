package com.room209.semh.security;

import com.room209.semh.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class CurrentUser {
  private final String mode;

  public CurrentUser() {
    this("STANDARD");
  }

  @Autowired
  public CurrentUser(@Value("${semh.mode:STANDARD}") String mode) {
    this.mode = mode;
  }

  public record Actor(long id, String role, String fullName, String email) implements java.security.Principal {
    public Actor(long id, String role, String fullName) { this(id, role, fullName, null); }
    @Override public String getName() { return email == null ? Long.toString(id) : email; }
  }

  public String mode() {
    return mode;
  }

  public Actor get() {
    var a = SecurityContextHolder.getContext().getAuthentication();
    if (a == null || !(a.getPrincipal() instanceof Actor actor))
      throw new BusinessException(401, "SESSION_REQUIRED", "Phiên đăng nhập không hợp lệ");
    return actor;
  }

  public Actor operator() {
    var a = get();
    if (!"Operator".equals(a.role()))
      throw new BusinessException(403, "OPERATOR_REQUIRED", "Chỉ Operator được thực hiện");
    return a;
  }
}
