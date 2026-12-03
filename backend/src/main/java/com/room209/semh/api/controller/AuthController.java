package com.room209.semh.api.controller;

import com.room209.semh.common.*;
import com.room209.semh.common.exception.BusinessException;
import com.room209.semh.security.CurrentUser;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.Set;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
  private final Db db;
  private final BCryptPasswordEncoder encoder;
  private final Clock clock;
  private final CurrentUser current;

  public AuthController(Db db, BCryptPasswordEncoder encoder, Clock clock, CurrentUser current) {
    this.db = db;
    this.encoder = encoder;
    this.clock = clock;
    this.current = current;
  }

  public record Login(@NotBlank @Email String email, @NotBlank String password) {}

  @GetMapping("/csrf")
  public Object csrf(CsrfToken token) {
    return Db.map("token", token.getToken(), "headerName", token.getHeaderName());
  }

  @PostMapping("/login")
  @Transactional
  public Object login(@Valid @RequestBody Login request, HttpServletRequest http) {
    var rows = db.rows("select * from users where lower(email)=lower(?)", request.email().trim());
    if (rows.isEmpty()
        || !encoder.matches(request.password(), rows.getFirst().get("password_hash").toString()))
      throw new BusinessException(401, "BAD_CREDENTIALS", "Sai thông tin đăng nhập");
    var u = rows.getFirst();
    if (!u.get("status").equals("Active"))
      throw new BusinessException(403, "USER_INACTIVE", "Tài khoản đã ngừng hoạt động");
    db.row("select id from users where id=? for update", u.get("id"));
    var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    var old = http.getSession(false);
    if (old != null) {
      db.jdbc.update(
          "update user_sessions set revoked=true,revoked_at=? where session_id=? and not revoked",
          now,
          old.getId());
      old.invalidate();
    }
    db.jdbc.update(
        "update user_sessions set revoked=true,revoked_at=? where user_id=? and not revoked",
        now,
        u.get("id"));
    var session = http.getSession(true);
    session.setMaxInactiveInterval(1800);
    var expires =
        now.plusHours(Set.of("Operator", "Admin").contains(u.get("role")) ? 8 : 24);
    db.jdbc.update(
        "insert into user_sessions(session_id,user_id,expires_at) values (?,?,?)",
        session.getId(),
        u.get("id"),
        expires);
    return Db.map(
        "userId",
        u.get("id"),
        "fullName",
        u.get("full_name"),
        "role",
        u.get("role"),
        "status",
        u.get("status"),
        "expiresAt",
        expires);
  }

  @PostMapping("/logout")
  @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
  @Transactional
  public void logout(HttpServletRequest http) {
    current.get();
    var s = http.getSession(false);
    if (s != null) {
      db.jdbc.update(
          "update user_sessions set revoked=true,revoked_at=? where session_id=?",
          OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
          s.getId());
      s.invalidate();
    }
    SecurityContextHolder.clearContext();
  }
}
