package com.room209.semh.service;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.common.Db;
import com.room209.semh.common.exception.BusinessException;
import com.room209.semh.integration.PostgresIntegrationTestSupport;
import com.room209.semh.security.CurrentUser;
import com.room209.semh.security.CurrentUser.Actor;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Integration tests for UC01–UC03, UC26 session security, NFR-05 RBAC, and
 * SecurityConfig/CurrentUser authorization audit against real Embedded PostgreSQL 17.
 */
class AuthenticationServiceTest extends PostgresIntegrationTestSupport {

  @Autowired private CurrentUser currentUser;

  private HttpResponse<String> rawPost(
      HttpClient client, String path, String rawJson, Map<String, ?> csrfToken) throws Exception {
    var builder =
        HttpRequest.newBuilder(URI.create(baseUrl() + path))
            .header("Content-Type", "application/json");
    if (csrfToken != null) {
      builder.header(
          csrfToken.get("headerName").toString(), csrfToken.get("token").toString());
    }
    builder.POST(HttpRequest.BodyPublishers.ofString(rawJson));
    return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
  }

  private void assertNoSensitiveAuthFields(String responseBody) {
    String lower = responseBody.toLowerCase(Locale.ROOT);
    assertFalse(lower.contains("passwordhash"), "Must not leak passwordHash: " + responseBody);
    assertFalse(lower.contains("password_hash"), "Must not leak password_hash: " + responseBody);
    assertFalse(lower.contains("sessionid"), "Must not leak sessionId: " + responseBody);
    assertFalse(lower.contains("session_id"), "Must not leak session_id: " + responseBody);
  }

  private Map<String, Object> registerUser(
      HttpClient client,
      String email,
      String password,
      String confirmPassword,
      String fullName,
      String phoneNumber,
      String studentCode,
      String role)
      throws Exception {
    var body = new java.util.LinkedHashMap<String, Object>();
    body.put("email", email);
    body.put("password", password);
    body.put("confirmPassword", confirmPassword);
    body.put("fullName", fullName);
    if (phoneNumber != null) body.put("phoneNumber", phoneNumber);
    if (studentCode != null) body.put("studentCode", studentCode);
    if (role != null) body.put("role", role);
    var res = http(client, "POST", "/api/v1/auth/register", body, csrf(client));
    return Db.map("status", res.statusCode(), "body", res.body());
  }

  @Test
  @DisplayName("UC01/NFR-05: All 4 seeded accounts + case-insensitive email login, cookie flags, no secret leaks")
  void loginAllSeededAccountsAndCaseInsensitiveEmailAndSessionMetadata() throws Exception {
    List<List<String>> accounts =
        List.of(
            List.of("admin.demo@school.example", "Admin"),
            List.of("operator.demo@school.example", "Operator"),
            List.of("student.demo@school.example", "Student"),
            List.of("pev.demo@school.example", "PrivateEVOwner"));

    for (var account : accounts) {
      String email = account.get(0);
      String expectedRole = account.get(1);
      var client = client();
      var token = csrf(client);
      var res =
          http(
              client,
              "POST",
              "/api/v1/auth/login",
              Db.map("email", email, "password", "Demo@123"),
              token);
      assertEquals(200, res.statusCode(), "Login failed for " + email + ": " + res.body());
      assertNoSensitiveAuthFields(res.body());

      var payload = json.object(res.body());
      assertEquals(expectedRole, payload.get("role"));
      assertEquals("Active", payload.get("status"));
      assertNotNull(payload.get("userId"));
      assertNotNull(payload.get("expiresAt"));

      List<String> cookies = res.headers().allValues("Set-Cookie");
      String jsessionCookie =
          cookies.stream()
              .filter(c -> c.startsWith("JSESSIONID="))
              .findFirst()
              .orElseThrow(() -> new AssertionError("Missing JSESSIONID Set-Cookie: " + cookies));
      String lowerCookie = jsessionCookie.toLowerCase(Locale.ROOT);
      assertTrue(lowerCookie.contains("httponly"), "Cookie must be HttpOnly: " + jsessionCookie);
      assertTrue(
          lowerCookie.contains("samesite=lax"),
          "Cookie must have SameSite=Lax: " + jsessionCookie);

      var me = http(client, "GET", "/api/v1/users/me");
      assertEquals(200, me.statusCode(), me.body());
      assertEquals(expectedRole, json.object(me.body()).get("role"));
    }

    // Case-insensitive email login
    var mixedClient = client();
    var mixedRes =
        http(
            mixedClient,
            "POST",
            "/api/v1/auth/login",
            Db.map("email", "Student.Demo@SCHOOL.EXAMPLE", "password", "Demo@123"),
            csrf(mixedClient));
    assertEquals(200, mixedRes.statusCode(), mixedRes.body());
    assertEquals("Student", json.object(mixedRes.body()).get("role"));
    assertEquals(
        4L, db.count("select count(*) from user_sessions where revoked=false"));
    assertEquals(
        1L, db.count("select count(*) from user_sessions where user_id=3 and not revoked"));
  }

  @Test
  @DisplayName("UC01/NFR-05: Wrong password -> 401, Inactive -> 403, missing/invalid CSRF -> 403")
  void loginRejectsWrongPasswordInactiveUserAndMissingOrInvalidCsrf() throws Exception {
    var client = client();

    // Missing CSRF on login -> 403 CSRF_INVALID
    var noCsrf =
        http(
            client,
            "POST",
            "/api/v1/auth/login",
            Db.map("email", "student.demo@school.example", "password", "Demo@123"),
            null);
    assertEquals(403, noCsrf.statusCode());
    assertEquals("CSRF_INVALID", json.object(noCsrf.body()).get("code"));

    // Invalid CSRF token on login -> 403 CSRF_INVALID
    var validCsrf = csrf(client);
    var badCsrf =
        http(
            client,
            "POST",
            "/api/v1/auth/login",
            Db.map("email", "student.demo@school.example", "password", "Demo@123"),
            Db.map("headerName", validCsrf.get("headerName"), "token", "invalid-csrf-token"));
    assertEquals(403, badCsrf.statusCode());
    assertEquals("CSRF_INVALID", json.object(badCsrf.body()).get("code"));

    // Missing CSRF on register -> 403
    var noCsrfRegister =
        http(
            client,
            "POST",
            "/api/v1/auth/register",
            Db.map(
                "email",
                "nocsrf@school.example",
                "password",
                "ValidPass@1",
                "confirmPassword",
                "ValidPass@1",
                "fullName",
                "No CSRF"),
            null);
    assertEquals(403, noCsrfRegister.statusCode());

    // Wrong password -> 401
    var wrongPw =
        http(
            client,
            "POST",
            "/api/v1/auth/login",
            Db.map("email", "student.demo@school.example", "password", "WrongPass@1"),
            csrf(client));
    assertEquals(401, wrongPw.statusCode());
    assertEquals("BAD_CREDENTIALS", json.object(wrongPw.body()).get("code"));

    // Unknown email -> 401
    var unknown =
        http(
            client,
            "POST",
            "/api/v1/auth/login",
            Db.map("email", "nonexistent@school.example", "password", "Demo@123"),
            csrf(client));
    assertEquals(401, unknown.statusCode());

    // Inactive account with valid password -> 403 USER_INACTIVE
    db.jdbc.update("update users set status='Inactive' where email='student.demo@school.example'");
    var inactiveValidPw =
        http(
            client,
            "POST",
            "/api/v1/auth/login",
            Db.map("email", "student.demo@school.example", "password", "Demo@123"),
            csrf(client));
    assertEquals(403, inactiveValidPw.statusCode());
    assertEquals("USER_INACTIVE", json.object(inactiveValidPw.body()).get("code"));

    // Inactive account with wrong password -> 401 (does not leak Inactive status)
    var inactiveWrongPw =
        http(
            client,
            "POST",
            "/api/v1/auth/login",
            Db.map("email", "student.demo@school.example", "password", "Wrong@123"),
            csrf(client));
    assertEquals(401, inactiveWrongPw.statusCode());
    assertEquals(0L, db.count("select count(*) from user_sessions"));
  }

  @Test
  @DisplayName("UC01: Same-client re-login rotates session ID and revokes prior session row")
  void sameClientReLoginRevokesPreviousSessionAndRotatesSessionId() throws Exception {
    var client = client();
    login(client, "student.demo@school.example");
    var firstRows =
        db.rows("select session_id, revoked from user_sessions where user_id=3 order by created_at");
    assertEquals(1, firstRows.size());
    String firstSid = firstRows.getFirst().get("session_id").toString();

    login(client, "student.demo@school.example");
    var afterRows =
        db.rows("select session_id, revoked from user_sessions where user_id=3 order by created_at");
    assertEquals(2, afterRows.size());
    assertEquals(
        Boolean.TRUE,
        db.row("select revoked from user_sessions where session_id=?", firstSid).get("revoked"));
    long activeCount =
        db.count("select count(*) from user_sessions where user_id=3 and not revoked");
    assertEquals(1L, activeCount);
    assertEquals(200, http(client, "GET", "/api/v1/users/me").statusCode());
  }

  @Test
  @DisplayName("UC01 [APP-DEFECT]: Re-login from a new client revokes previous user session (single-active-session)")
  void singleActiveSessionRevocationAcrossDifferentClients_AppDefect() throws Exception {
    var clientA = client();
    login(clientA, "student.demo@school.example");
    assertEquals(200, http(clientA, "GET", "/api/v1/users/me").statusCode());

    var clientB = client();
    login(clientB, "student.demo@school.example");
    assertEquals(200, http(clientB, "GET", "/api/v1/users/me").statusCode());

    // Final Report UC-01 Normal Flow step 6 (ch2_requirements.tex:127), ch4_architecture.tex:162,
    // ch5_design_trace.tex:44-45 require revoking ALL open sessions of the account on new login.
    // AuthController.java:49-56 only checks http.getSession(false) on the incoming request.
    assertEquals(
        1L,
        db.count("select count(*) from user_sessions where user_id=3 and not revoked"),
        "[APP-DEFECT] AuthController.java:49-56 only revokes current HttpSession, leaving prior"
            + " clientA session active in user_sessions");
    assertEquals(
        401,
        http(clientA, "GET", "/api/v1/users/me").statusCode(),
        "[APP-DEFECT] Old clientA cookie must be rejected with 401 after clientB logs in");
  }

  @Test
  @DisplayName("UC01: Session absolute expiry is 8h for Operator/Admin and 24h for Student/PrivateEVOwner")
  void sessionExpiryEnforcedAt8HoursForOperatorAdminAnd24HoursForStudentOwner() throws Exception {
    var admin = client();
    var operator = client();
    var student = client();
    var owner = client();
    login(admin, "admin.demo@school.example");
    login(operator, "operator.demo@school.example");
    login(student, "student.demo@school.example");
    login(owner, "pev.demo@school.example");

    // Advance 7h 59m 50s -> all 4 still valid
    clock.advance(8L * 3600L - 10L);
    assertEquals(200, http(admin, "GET", "/api/v1/users/me").statusCode());
    assertEquals(200, http(operator, "GET", "/api/v1/users/me").statusCode());
    assertEquals(200, http(student, "GET", "/api/v1/users/me").statusCode());
    assertEquals(200, http(owner, "GET", "/api/v1/users/me").statusCode());

    // Advance remaining 10s -> 8h exact: Admin & Operator expire, Student & PrivateEVOwner remain 200
    clock.advance(10L);
    assertEquals(401, http(admin, "GET", "/api/v1/users/me").statusCode());
    assertEquals(401, http(operator, "GET", "/api/v1/users/me").statusCode());
    assertEquals(200, http(student, "GET", "/api/v1/users/me").statusCode());
    assertEquals(200, http(owner, "GET", "/api/v1/users/me").statusCode());

    // Advance to 23h 59m 50s -> Student & PrivateEVOwner still valid
    clock.advance(16L * 3600L - 10L);
    assertEquals(200, http(student, "GET", "/api/v1/users/me").statusCode());
    assertEquals(200, http(owner, "GET", "/api/v1/users/me").statusCode());

    // Advance remaining 10s -> 24h exact: Student & PrivateEVOwner expire
    clock.advance(10L);
    assertEquals(401, http(student, "GET", "/api/v1/users/me").statusCode());
    assertEquals(401, http(owner, "GET", "/api/v1/users/me").statusCode());
  }

  @Test
  @DisplayName("UC01/UC03: Logout requires valid CSRF, returns 204, sets revoked=true, rejects subsequent calls")
  void logoutRevokesSessionInDbAndRejectsSubsequentRequests() throws Exception {
    var client = client();
    login(client, "student.demo@school.example");
    assertEquals(200, http(client, "GET", "/api/v1/users/me").statusCode());

    // Missing CSRF on logout -> 403
    assertEquals(403, http(client, "POST", "/api/v1/auth/logout", null, null).statusCode());

    var logoutRes = http(client, "POST", "/api/v1/auth/logout", null, csrf(client));
    assertEquals(204, logoutRes.statusCode(), logoutRes.body());

    var session = db.row("select revoked, revoked_at from user_sessions where user_id=3");
    assertEquals(Boolean.TRUE, session.get("revoked"));
    assertNotNull(session.get("revoked_at"));

    // Subsequent authenticated call must fail with 401
    assertEquals(401, http(client, "GET", "/api/v1/users/me").statusCode());
  }

  @Test
  @DisplayName("UC02: Public registration creates Student and PrivateEVOwner (201) without auto-login")
  void testRegisterSuccess() throws Exception {
    // 1. Register Student (aligned with auth-catalog-local.ps1)
    var studentClient = client();
    String studentEmail = "New.Student." + UUID.randomUUID().toString().substring(0, 8) + "@school.example";
    var regStudent =
        registerUser(
            studentClient,
            studentEmail,
            "Local-test-987654",
            "Local-test-987654",
            "Test Local Student",
            "0912345678",
            "2419999",
            "Student");
    assertEquals(201, regStudent.get("status"), regStudent.get("body").toString());
    assertNoSensitiveAuthFields(regStudent.get("body").toString());

    var studentBody = json.object(regStudent.get("body").toString());
    assertEquals("Student", studentBody.get("role"));
    assertEquals(studentEmail.toLowerCase(Locale.ROOT), studentBody.get("email"));
    assertEquals(0, ((Number) studentBody.get("version")).intValue());

    // Must NOT auto-login after registration
    assertEquals(401, http(studentClient, "GET", "/api/v1/users/me").statusCode());

    // Can now login and access student catalog
    login(studentClient, studentEmail, "Local-test-987654");
    assertEquals(200, http(studentClient, "GET", "/api/v1/users/me").statusCode());
    var catalog = http(studentClient, "GET", "/api/v1/catalog/search?page=0&size=10");
    assertEquals(200, catalog.statusCode(), catalog.body());

    // 2. Register PrivateEVOwner
    var ownerClient = client();
    String ownerEmail = "new.owner." + UUID.randomUUID().toString().substring(0, 8) + "@school.example";
    var regOwner =
        registerUser(
            ownerClient,
            ownerEmail,
            "OwnerPass@123",
            "OwnerPass@123",
            "Test Private Owner",
            "0987654321",
            null,
            "PrivateEVOwner");
    assertEquals(201, regOwner.get("status"), regOwner.get("body").toString());
    assertEquals(
        "PrivateEVOwner", json.object(regOwner.get("body").toString()).get("role"));
    assertEquals(401, http(ownerClient, "GET", "/api/v1/users/me").statusCode());

    login(ownerClient, ownerEmail, "OwnerPass@123");
    assertEquals(200, http(ownerClient, "GET", "/api/v1/catalog/my-vehicles").statusCode());
  }

  @Test
  @DisplayName("UC02: Registration rejects duplicate email (409), invalid inputs (400), Operator/Admin roles (403)")
  void testRegisterDuplicateEmailAndValidationAndRoleRestriction() throws Exception {
    var client = client();

    // Duplicate email (case-insensitive) -> 409
    var dup =
        registerUser(
            client,
            "STUDENT.DEMO@school.example",
            "ValidPass@123",
            "ValidPass@123",
            "Duplicate User",
            "0912345678",
            "2410001",
            "Student");
    assertEquals(409, dup.get("status"));

    // Password mismatch -> 400
    var mismatch =
        registerUser(
            client,
            "mismatch@school.example",
            "ValidPass@123",
            "Different@123",
            "Mismatch User",
            "0912345678",
            null,
            "Student");
    assertEquals(400, mismatch.get("status"));

    // Password < 8 chars -> 400
    var shortPw =
        registerUser(
            client,
            "shortpw@school.example",
            "Short1!",
            "Short1!",
            "Short Pw",
            "0912345678",
            null,
            "Student");
    assertEquals(400, shortPw.get("status"));

    // Password > 72 bytes -> 400
    String tooLongPw = "A".repeat(73);
    var longPw =
        registerUser(
            client,
            "longpw@school.example",
            tooLongPw,
            tooLongPw,
            "Long Pw",
            "0912345678",
            null,
            "Student");
    assertEquals(400, longPw.get("status"));

    // Invalid phone number formats -> 400
    for (String badPhone : List.of("1234567890", "012345678", "09123abc90")) {
      var badPhoneRes =
          registerUser(
              client,
              "badphone." + badPhone + "@school.example",
              "ValidPass@123",
              "ValidPass@123",
              "Bad Phone",
              badPhone,
              null,
              "Student");
      assertEquals(400, badPhoneRes.get("status"), "Expected 400 for phone=" + badPhone);
    }

    // Self-registration as Operator or Admin -> 403 Forbidden
    for (String privilegedRole : List.of("Operator", "Admin", "ADMIN", "operator")) {
      var forbidden =
          registerUser(
              client,
              "priv." + privilegedRole + "@school.example",
              "ValidPass@123",
              "ValidPass@123",
              "Privilege Escalation",
              "0912345678",
              null,
              privilegedRole);
      assertEquals(
          403,
          forbidden.get("status"),
          "Expected 403 for role=" + privilegedRole + ", got: " + forbidden);
    }
  }

  @Test
  @DisplayName("UC03: GET/PUT /api/v1/users/me auth, optimistic version conflict (409), and mass-assignment protection")
  void testUpdateProfileOptimisticLockAndMassAssignmentProtection() throws Exception {
    var anon = client();
    assertEquals(401, http(anon, "GET", "/api/v1/users/me").statusCode());
    assertEquals(
        401,
        http(
                anon,
                "PUT",
                "/api/v1/users/me",
                Db.map("fullName", "Anon", "phoneNumber", "0912345678", "expectedVersion", 0),
                csrf(anon))
            .statusCode());

    var student = client();
    login(student, "student.demo@school.example");
    var meRes = http(student, "GET", "/api/v1/users/me");
    assertEquals(200, meRes.statusCode(), meRes.body());
    assertNoSensitiveAuthFields(meRes.body());
    var me = json.object(meRes.body());
    long initialVersion = ((Number) me.get("version")).longValue();

    // Update profile -> 200 and version increments
    var updateBody =
        Db.map(
            "fullName",
            "Nguyễn An Updated",
            "phoneNumber",
            "0988777666",
            "expectedVersion",
            initialVersion);
    var updatedRes = http(student, "PUT", "/api/v1/users/me", updateBody, csrf(student));
    assertEquals(200, updatedRes.statusCode(), updatedRes.body());
    var updated = json.object(updatedRes.body());
    assertEquals("Nguyễn An Updated", updated.get("fullName"));
    assertEquals("0988777666", updated.get("phoneNumber"));
    long nextVersion = ((Number) updated.get("version")).longValue();
    assertTrue(nextVersion > initialVersion, "Version must increment on profile update");

    // Stale expectedVersion -> 409 Conflict
    var staleRes = http(student, "PUT", "/api/v1/users/me", updateBody, csrf(student));
    assertEquals(409, staleRes.statusCode(), staleRes.body());

    // Invalid phone number on profile update -> 400
    var badPhoneRes =
        http(
            student,
            "PUT",
            "/api/v1/users/me",
            Db.map("fullName", "Valid Name", "phoneNumber", "9999", "expectedVersion", nextVersion),
            csrf(student));
    assertEquals(400, badPhoneRes.statusCode());

    // Mass-assignment attempt: send email/role/status/studentCode in payload
    var massAssignBody =
        Db.map(
            "fullName",
            "Mass Assign Attempt",
            "phoneNumber",
            "0911222333",
            "expectedVersion",
            nextVersion,
            "email",
            "pwned@school.example",
            "role",
            "Admin",
            "status",
            "Inactive",
            "studentCode",
            "9999999");
    var massRes = http(student, "PUT", "/api/v1/users/me", massAssignBody, csrf(student));
    assertTrue(
        massRes.statusCode() == 200 || massRes.statusCode() == 400,
        "Mass assignment should either ignore protected fields (200) or reject (400), got: "
            + massRes.statusCode());

    var dbUser = db.row("select email, role, status, student_code from users where id=3");
    assertEquals("student.demo@school.example", dbUser.get("email"));
    assertEquals("Student", dbUser.get("role"));
    assertEquals("Active", dbUser.get("status"));
    assertEquals("0000001", dbUser.get("student_code"));
  }

  @Test
  @DisplayName("NFR-05/RBAC: Matrix across Anonymous + 4 roles + CurrentUser.operator() TESTING check")
  void fullRbacMatrixAcrossAll4RolesAndAnonymous() throws Exception {
    var anon = client();
    var student = client();
    var owner = client();
    var operator = client();
    var admin = client();

    login(student, "student.demo@school.example");
    login(owner, "pev.demo@school.example");
    login(operator, "operator.demo@school.example");
    login(admin, "admin.demo@school.example");

    // 1. Public IoT monitor feed: 200 for anonymous and all 4 roles
    for (var c : List.of(anon, student, owner, operator, admin)) {
      assertEquals(200, http(c, "GET", "/api/v1/iot-monitor/feed").statusCode());
    }

    // 2. /api/v1/admin/** : 401 anon, 403 Student/PrivateEVOwner/Operator, 200 Admin
    assertEquals(401, http(anon, "GET", "/api/v1/admin/hubs").statusCode());
    assertEquals(403, http(student, "GET", "/api/v1/admin/hubs").statusCode());
    assertEquals(403, http(owner, "GET", "/api/v1/admin/hubs").statusCode());
    assertEquals(403, http(operator, "GET", "/api/v1/admin/hubs").statusCode());
    assertEquals(200, http(admin, "GET", "/api/v1/admin/hubs").statusCode());
    assertEquals(403, http(operator, "GET", "/api/v1/admin/users").statusCode());
    assertEquals(200, http(admin, "GET", "/api/v1/admin/users").statusCode());

    // 3. /api/v1/catalog/my-vehicles: GET 401 anon / 200 auth; POST 401 anon / 403 non-PrivateEVOwner
    assertEquals(401, http(anon, "GET", "/api/v1/catalog/my-vehicles").statusCode());
    assertEquals(200, http(student, "GET", "/api/v1/catalog/my-vehicles").statusCode());
    assertEquals(200, http(owner, "GET", "/api/v1/catalog/my-vehicles").statusCode());
    assertEquals(200, http(operator, "GET", "/api/v1/catalog/my-vehicles").statusCode());
    assertEquals(200, http(admin, "GET", "/api/v1/catalog/my-vehicles").statusCode());

    var validPrivateVeh =
        Db.map(
            "code",
            "PEV-RBAC-01",
            "licensePlate",
            "59X3-888.88",
            "vehicleTypeId",
            2,
            "initialBatteryLevel",
            90);
    assertEquals(
        401, http(anon, "POST", "/api/v1/catalog/my-vehicles", validPrivateVeh, csrf(anon)).statusCode());
    assertEquals(
        403,
        http(student, "POST", "/api/v1/catalog/my-vehicles", validPrivateVeh, csrf(student))
            .statusCode());
    assertEquals(
        403,
        http(operator, "POST", "/api/v1/catalog/my-vehicles", validPrivateVeh, csrf(operator))
            .statusCode());
    assertEquals(
        403,
        http(admin, "POST", "/api/v1/catalog/my-vehicles", validPrivateVeh, csrf(admin))
            .statusCode());
    assertEquals(
        201,
        http(owner, "POST", "/api/v1/catalog/my-vehicles", validPrivateVeh, csrf(owner))
            .statusCode());

    // 4. /api/v1/occ/monitoring/overview:
    // SecurityConfig:43-44 permits Operator & Admin; CurrentUser.operator() rejects non-Operator in TESTING mode.
    // Note [SPEC-CONFLICT]: ch4_architecture.tex:160 says /api/v1/occ/** allows Operator & Admin at URL filter,
    // whereas BACKEND_DESIGN.md:80 & API_CONTRACT.md:57 restrict /occ/** to Operator only.
    assertEquals(401, http(anon, "GET", "/api/v1/occ/monitoring/overview").statusCode());
    assertEquals(403, http(student, "GET", "/api/v1/occ/monitoring/overview").statusCode());
    assertEquals(403, http(owner, "GET", "/api/v1/occ/monitoring/overview").statusCode());
    assertEquals(200, http(operator, "GET", "/api/v1/occ/monitoring/overview").statusCode());
    assertEquals(403, http(admin, "GET", "/api/v1/occ/monitoring/overview").statusCode());

    // 5. /api/v1/demo/connections with VALID DTO payload:
    // SecurityConfig:45-46 permits all 4 roles, then CurrentUser.operator() rejects non-Operator in TESTING mode.
    var validConnDto =
        Db.map(
            "commandId",
            "rbac-conn-" + UUID.randomUUID(),
            "sessionId",
            1L,
            "chargingPointId",
            1L,
            "action",
            "CONNECT",
            "versions",
            List.of(ref("CHARGING_POINT", 1L)));
    assertEquals(
        401,
        http(anon, "POST", "/api/v1/demo/connections", validConnDto, csrf(anon)).statusCode());
    assertEquals(
        403,
        http(student, "POST", "/api/v1/demo/connections", validConnDto, csrf(student))
            .statusCode());
    assertEquals(
        403,
        http(owner, "POST", "/api/v1/demo/connections", validConnDto, csrf(owner)).statusCode());
    assertEquals(
        403,
        http(admin, "POST", "/api/v1/demo/connections", validConnDto, csrf(admin)).statusCode());
    // Operator passes SecurityConfig + CurrentUser.operator() + TelemetryService.guard()
    // (returns 404 for nonexistent sessionId=1 rather than 401/403)
    assertEquals(
        404,
        http(operator, "POST", "/api/v1/demo/connections", validConnDto, csrf(operator))
            .statusCode());

    // GET /api/v1/demo/heartbeat across all roles
    assertEquals(401, http(anon, "GET", "/api/v1/demo/heartbeat").statusCode());
    assertEquals(403, http(student, "GET", "/api/v1/demo/heartbeat").statusCode());
    assertEquals(403, http(owner, "GET", "/api/v1/demo/heartbeat").statusCode());
    assertEquals(403, http(admin, "GET", "/api/v1/demo/heartbeat").statusCode());
    assertEquals(200, http(operator, "GET", "/api/v1/demo/heartbeat").statusCode());

    // 6. Direct CurrentUser.operator() check in TESTING mode (System.getenv("SEMH_MODE") != "DEMO")
    assertFalse(
        "DEMO".equalsIgnoreCase(System.getenv("SEMH_MODE")),
        "Precondition: OS SEMH_MODE env must not be DEMO during TESTING suite");
    try {
      for (String nonOpRole : List.of("Student", "PrivateEVOwner", "Admin")) {
        var actor = new Actor(99L, nonOpRole, "Test " + nonOpRole, nonOpRole + "@school.example");
        SecurityContextHolder.getContext()
            .setAuthentication(
                new UsernamePasswordAuthenticationToken(
                    actor, null, List.of(new SimpleGrantedAuthority("ROLE_" + nonOpRole))));
        BusinessException ex =
            assertThrows(BusinessException.class, () -> currentUser.operator());
        assertEquals(403, ex.status());
        assertEquals("OPERATOR_REQUIRED", ex.code());
      }
      var opActor = new Actor(2L, "Operator", "Test Op", "operator.demo@school.example");
      SecurityContextHolder.getContext()
          .setAuthentication(
              new UsernamePasswordAuthenticationToken(
                  opActor, null, List.of(new SimpleGrantedAuthority("ROLE_Operator"))));
      assertEquals("Operator", currentUser.operator().role());
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  @Test
  @DisplayName("RBAC Audit (a) [APP-DEFECT]: Admin must receive 403 on /api/v1/occ/trips/assistance")
  void adminAccessToOccAssistedTripsViolatesBackendDesign_AppDefect() throws Exception {
    var admin = client();
    login(admin, "admin.demo@school.example");

    // BACKEND_DESIGN.md:80 & 87-88 + API_CONTRACT.md:47 explicitly prohibit Admin on /occ/** and /occ/trips/return.
    // SecurityConfig.java:43-44 permits hasAnyRole("Operator", "Admin") on /api/v1/occ/** and
    // AssistedTripController.java:6-10 does not call current.operator().
    var res = http(admin, "GET", "/api/v1/occ/trips/assistance");
    assertEquals(
        403,
        res.statusCode(),
        "[APP-DEFECT] SecurityConfig.java:43-44 + AssistedTripController.java:6-10 allow Admin"
            + " to get HTTP "
            + res.statusCode()
            + " on /api/v1/occ/trips/assistance; violates BACKEND_DESIGN.md:80,87-88");
  }

  @Test
  @DisplayName("RBAC Audit (b) [APP-DEFECT]: Non-Operator sending invalid JSON/DTO to /api/v1/demo/connections must get 403 before 400")
  void invalidJsonOnDemoConnectionsReturns400Before403ForNonOperator_AppDefect() throws Exception {
    var admin = client();
    login(admin, "admin.demo@school.example");

    // 1. Invalid DTO fields (fails @Valid DemoConnectionRequest before method body current.operator())
    var invalidDtoRes =
        http(
            admin,
            "POST",
            "/api/v1/demo/connections",
            Db.map("chargingPointId", 1, "action", "CONNECT"),
            csrf(admin));
    assertEquals(
        403,
        invalidDtoRes.statusCode(),
        "[APP-DEFECT] SecurityConfig.java:45-46 permits Admin/Student on /api/v1/demo/**, so"
            + " TelemetryController.java:25 @Valid returns HTTP "
            + invalidDtoRes.statusCode()
            + " ("
            + invalidDtoRes.body()
            + ") before CurrentUser.operator() can reject with 403");

    // 2. Malformed JSON syntax
    var malformedRes = rawPost(admin, "/api/v1/demo/connections", "{bad-json", csrf(admin));
    assertEquals(
        403,
        malformedRes.statusCode(),
        "[APP-DEFECT] SecurityConfig.java:45-46 allows Admin to reach Jackson parsing -> HTTP "
            + malformedRes.statusCode()
            + " instead of 403");
  }
}
