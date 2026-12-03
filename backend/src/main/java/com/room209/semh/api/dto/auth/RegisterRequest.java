package com.room209.semh.api.dto.auth;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC02.
 *
 * TÁC DỤNG
 * Dữ liệu tự đăng ký Student.
 *
 * FLOW DỰ KIẾN
 * email, password, confirmPassword, fullName, phoneNumber, studentCode -> validation ->
 * AuthenticationService.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Email trường @hcmut.edu.vn, password >=8 có hoa/thường/số/ký tự đặc biệt, confirm khớp. Email chuẩn hóa
 * và unique ở DB; không nhận role/status từ client. Số điện thoại map User.phoneNumber qua V3.
 *
 * THIẾT KẾ ĐÃ CHỐT: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Chưa có field/method/annotation thực thi; tên lớp trống không có nghĩa chức năng đã chạy.
 */
public class RegisterRequest {
    // Chưa hiện thực.
}
