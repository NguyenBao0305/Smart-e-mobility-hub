package com.room209.semh.service;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC01–03, thu hồi phiên UC26.
 *
 * TÁC DỤNG
 * Gộp xác thực, quản lý phiên và hồ sơ; dùng Spring Security session cookie.
 *
 * FLOW DỰ KIẾN
 * BCrypt + User Active -> đổi session id -> lưu SecurityContext/HttpSession và UserSession -> response
 * không chứa token; profile theo CurrentUser.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực kiểm tra sessionId/revoked/expiresAt/User.status ở mỗi request; logout invalidate và revoke
 * đúng phiên. Student/chủ xe tối đa 24h, Operator/Admin 8h; kiểm tra hạn tuyệt đối ngoài idle timeout. Lưu
 * user thất bại không thu hồi phiên. Profile chỉ fullName/phoneNumber; không tự cấp role.
 *
 * THIẾT KẾ ĐÃ CHỐT: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Chưa có field/method/annotation thực thi; tên lớp trống không có nghĩa chức năng đã chạy.
 */
public class AuthenticationService {
    // Chưa hiện thực.
}
