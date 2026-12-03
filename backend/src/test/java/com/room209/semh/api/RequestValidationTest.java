package com.room209.semh.api;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.api.controller.UserProfileController;
import com.room209.semh.api.dto.charging.ChargingOperationRequest;
import com.room209.semh.api.dto.charging.ChargingRequest;
import com.room209.semh.api.dto.dispatch.DispatchRequest;
import com.room209.semh.api.dto.incident.IncidentRequest;
import com.room209.semh.api.dto.telemetry.DemoEventRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Kiểm thử tự động tính hợp lệ của DTO đầu vào (Input Bean Validation - JSR-380).
 * Đảm bảo các ràng buộc NotBlank, Email, Size, Pattern, Min/Max được thực thi chuẩn xác.
 */
class RequestValidationTest {

  private static Validator validator;

  @BeforeAll
  static void setUp() {
    ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
    validator = factory.getValidator();
  }

  @Test
  @DisplayName("Register: Dữ liệu đầy đủ và đúng định dạng -> Không có lỗi vi phạm")
  void testValidRegistration() {
    var reg = new UserProfileController.Register(
        "student.valid@smartcampus.edu.vn",
        "P@ssword123",
        "P@ssword123",
        "Nguyen Van A",
        "0912345678",
        "20210001",
        "Student"
    );
    Set<ConstraintViolation<UserProfileController.Register>> violations = validator.validate(reg);
    assertTrue(violations.isEmpty(), "Dữ liệu hợp lệ không được sinh lỗi vi phạm");
  }

  @Test
  @DisplayName("Register: Email sai định dạng -> Bị bắt lỗi vi phạm")
  void testInvalidEmailRegistration() {
    var reg = new UserProfileController.Register(
        "invalid-email-without-at",
        "P@ssword123",
        "P@ssword123",
        "Nguyen Van A",
        "0912345678",
        "20210001",
        "Student"
    );
    Set<ConstraintViolation<UserProfileController.Register>> violations = validator.validate(reg);
    assertFalse(violations.isEmpty());
    assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("email")));
  }

  @Test
  @DisplayName("Register: Mật khẩu dưới 8 ký tự hoặc bỏ trống -> Bị bắt lỗi vi phạm")
  void testShortPasswordRegistration() {
    var reg = new UserProfileController.Register(
        "student@smartcampus.edu.vn",
        "short",
        "short",
        "Nguyen Van A",
        null,
        "20210001",
        "Student"
    );
    Set<ConstraintViolation<UserProfileController.Register>> violations = validator.validate(reg);
    assertFalse(violations.isEmpty());
    assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("password")));
  }

  @Test
  @DisplayName("Register: Họ tên bị bỏ trống -> Bị bắt lỗi vi phạm")
  void testBlankFullNameRegistration() {
    var reg = new UserProfileController.Register(
        "student@smartcampus.edu.vn",
        "ValidPassword123",
        "ValidPassword123",
        "   ",
        null,
        "20210001",
        "Student"
    );
    Set<ConstraintViolation<UserProfileController.Register>> violations = validator.validate(reg);
    assertFalse(violations.isEmpty());
    assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("fullName")));
  }

  @Test
  @DisplayName("Profile Update: Null expectedVersion hoặc blank fullName -> Bị bắt lỗi vi phạm")
  void testProfileUpdateValidation() {
    var updateInvalid = new UserProfileController.Update("", "0912345678", null);
    Set<ConstraintViolation<UserProfileController.Update>> violations = validator.validate(updateInvalid);
    assertEquals(2, violations.size(), "Phải vi phạm cả 2 trường fullName và expectedVersion");
  }

  @Test
  @DisplayName("ChargingRequest: CommandId blank, vehicleId/hubId null hoặc urgencyFactor ngoài [0, 1] -> Bị bắt lỗi vi phạm")
  void testChargingRequestValidation() {
    // Trường hợp thiếu commandId và vehicleId
    var req1 = new ChargingRequest("", null, 1L, new BigDecimal("0.5"));
    Set<ConstraintViolation<ChargingRequest>> violations1 = validator.validate(req1);
    assertFalse(violations1.isEmpty());

    // Trường hợp urgencyFactor lớn hơn 1
    var req2 = new ChargingRequest("cmd-001", 1L, 2L, new BigDecimal("1.5"));
    Set<ConstraintViolation<ChargingRequest>> violations2 = validator.validate(req2);
    assertFalse(violations2.isEmpty());
    assertTrue(violations2.stream().anyMatch(v -> v.getPropertyPath().toString().equals("urgencyFactor")));

    // Trường hợp urgencyFactor âm
    var req3 = new ChargingRequest("cmd-001", 1L, 2L, new BigDecimal("-0.1"));
    Set<ConstraintViolation<ChargingRequest>> violations3 = validator.validate(req3);
    assertFalse(violations3.isEmpty());
  }

  @Test
  @DisplayName("ChargingOperationRequest: CommandId blank hoặc expectedVersion null -> Bị bắt lỗi vi phạm")
  void testChargingOperationRequestValidation() {
    var op = new ChargingOperationRequest("   ", null, "Lý do khẩn cấp", null, false, null, null);
    Set<ConstraintViolation<ChargingOperationRequest>> violations = validator.validate(op);
    assertFalse(violations.isEmpty());
    assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("commandId")));
    assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("expectedVersion")));
  }

  @Test
  @DisplayName("DispatchRequest: Danh sách vehicleIds rỗng hoặc thiếu Hub -> Bị bắt lỗi vi phạm")
  void testDispatchRequestValidation() {
    var req = new DispatchRequest(
        "cmd-dispatch-01",
        null, // sourceHubId null
        2L,
        List.of(), // vehicleIds rỗng
        List.of(),
        List.of(),
        "Ghi chú điều phối"
    );
    Set<ConstraintViolation<DispatchRequest>> violations = validator.validate(req);
    assertFalse(violations.isEmpty());
    assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("sourceHubId")));
    assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("vehicleIds")));
  }

  @Test
  @DisplayName("IncidentRequest: Sai định dạng enum deviceType hoặc severity -> Bị bắt lỗi vi phạm")
  void testIncidentRequestValidation() {
    var req = new IncidentRequest(
        "cmd-inc-01",
        "INVALID_DEVICE_TYPE",
        1L,
        "ERR_01",
        "INVALID_SEVERITY",
        "Mô tả sự cố"
    );
    Set<ConstraintViolation<IncidentRequest>> violations = validator.validate(req);
    assertFalse(violations.isEmpty());
    assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("deviceType")));
    assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("severity")));
  }

  @Test
  @DisplayName("DemoEventRequest: delaySeconds vượt ngưỡng tối đa 3600 -> Bị bắt lỗi vi phạm")
  void testDemoEventRequestValidation() {
    var req = new DemoEventRequest(
        "evt-001",
        "VEHICLE_BREAKDOWN",
        "VEH-01",
        null,
        7200 // > 3600 max
    );
    Set<ConstraintViolation<DemoEventRequest>> violations = validator.validate(req);
    assertFalse(violations.isEmpty());
    assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("delaySeconds")));
  }
}
