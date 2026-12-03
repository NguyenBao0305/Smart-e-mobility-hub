package com.room209.semh.api;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.common.exception.BusinessException;
import com.room209.semh.config.SecurityConfig;
import com.room209.semh.security.CurrentUser;
import com.room209.semh.security.CurrentUser.Actor;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * Kiểm thử tự động cơ chế An ninh & Phân quyền bảo mật (Security & Authorization).
 * Xác thực các quy tắc chặn quyền, kiểm tra phiên đăng nhập và mã hóa mật khẩu.
 */
class ApiSecurityTest {

  private CurrentUser currentUser;
  private BCryptPasswordEncoder passwordEncoder;

  @BeforeEach
  void setUp() {
    currentUser = new CurrentUser();
    passwordEncoder = new SecurityConfig().passwordEncoder();
    SecurityContextHolder.clearContext();
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  @DisplayName("Chưa đăng nhập (No SecurityContext) -> CurrentUser.get() ném lỗi 401 SESSION_REQUIRED")
  void testUnauthenticatedAccessThrows401() {
    SecurityContextHolder.getContext().setAuthentication(null);
    BusinessException ex = assertThrows(BusinessException.class, () -> currentUser.get());
    assertEquals(401, ex.status());
    assertEquals("SESSION_REQUIRED", ex.code());
  }

  @Test
  @DisplayName("Phiên đăng nhập không phải Actor hợp lệ -> Ném lỗi 401 SESSION_REQUIRED")
  void testInvalidPrincipalThrows401() {
    var anonymous = new UsernamePasswordAuthenticationToken("anonymousUser", null, List.of());
    SecurityContextHolder.getContext().setAuthentication(anonymous);
    BusinessException ex = assertThrows(BusinessException.class, () -> currentUser.get());
    assertEquals(401, ex.status());
    assertEquals("SESSION_REQUIRED", ex.code());
  }

  @Test
  @DisplayName("Sinh viên đăng nhập hợp lệ -> get() trả về Actor Student, nhưng gọi operator() bị chặn 403 OPERATOR_REQUIRED")
  void testStudentAccessDeniedToOperator() {
    var student = new Actor(101L, "Student", "Nguyen Van Sinh Vien", "student@smartcampus.edu.vn");
    var auth = new UsernamePasswordAuthenticationToken(
        student,
        null,
        List.of(new SimpleGrantedAuthority("ROLE_Student"))
    );
    SecurityContextHolder.getContext().setAuthentication(auth);

    Actor retrieved = currentUser.get();
    assertNotNull(retrieved);
    assertEquals("Student", retrieved.role());
    assertEquals(101L, retrieved.id());

    // Sinh viên gọi nghiệp vụ operator() -> Bị ném 403 OPERATOR_REQUIRED
    BusinessException ex = assertThrows(BusinessException.class, () -> currentUser.operator());
    assertEquals(403, ex.status());
    assertEquals("OPERATOR_REQUIRED", ex.code());
  }

  @Test
  @DisplayName("Chủ xe điện cá nhân (PrivateEVOwner) -> Không thể thực thi nghiệp vụ Operator")
  void testPrivateEVOwnerAccessDeniedToOperator() {
    var owner = new Actor(202L, "PrivateEVOwner", "Tran Thi Chu Xe", "owner@smartcampus.edu.vn");
    var auth = new UsernamePasswordAuthenticationToken(
        owner,
        null,
        List.of(new SimpleGrantedAuthority("ROLE_PrivateEVOwner"))
    );
    SecurityContextHolder.getContext().setAuthentication(auth);

    Actor retrieved = currentUser.get();
    assertEquals("PrivateEVOwner", retrieved.role());

    BusinessException ex = assertThrows(BusinessException.class, () -> currentUser.operator());
    assertEquals(403, ex.status());
    assertEquals("OPERATOR_REQUIRED", ex.code());
  }

  @Test
  @DisplayName("Điều hành viên (Operator) -> Thực thi operator() thành công và an toàn")
  void testOperatorAccessPermitted() {
    var op = new Actor(303L, "Operator", "Pham Van Dieu Hanh", "operator@smartcampus.edu.vn");
    var auth = new UsernamePasswordAuthenticationToken(
        op,
        null,
        List.of(new SimpleGrantedAuthority("ROLE_Operator"))
    );
    SecurityContextHolder.getContext().setAuthentication(auth);

    Actor opActor = currentUser.operator();
    assertNotNull(opActor);
    assertEquals("Operator", opActor.role());
    assertEquals(303L, opActor.id());
  }

  @Test
  @DisplayName("Mã hóa mật khẩu: PasswordEncoder băm BCrypt chuẩn xác, không lưu plaintext")
  void testPasswordEncoderHashing() {
    String rawPassword = "SecretPassword@2026";
    String hash = passwordEncoder.encode(rawPassword);

    assertNotNull(hash);
    assertNotEquals(rawPassword, hash);
    assertTrue(hash.startsWith("$2a$") || hash.startsWith("$2b$"), "Phải là định dạng hash BCrypt chuẩn");

    // Kiểm tra so khớp mật khẩu đúng
    assertTrue(passwordEncoder.matches(rawPassword, hash));

    // Mật khẩu sai phải trả về false
    assertFalse(passwordEncoder.matches("WrongPassword", hash));
  }
}
