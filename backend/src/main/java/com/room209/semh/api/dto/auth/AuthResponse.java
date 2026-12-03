package com.room209.semh.api.dto.auth;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC01–02.
 *
 * TÁC DỤNG
 * Response thông tin user và hạn phiên, không có JWT hay sessionId trong JSON.
 *
 * FLOW DỰ KIẾN
 * Login -> Set-Cookie HttpOnly riêng -> JSON user + expiresAt; Register ->201 User tóm tắt, chưa tạo phiên.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực record/class có userId/email/fullName/role/status/expiresAt theo thao tác. Không trả
 * passwordHash/session credential. Client lấy CSRF mới sau login/logout qua /auth/csrf.
 *
 * THIẾT KẾ ĐÃ CHỐT: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Chưa có field/method/annotation thực thi; tên lớp trống không có nghĩa chức năng đã chạy.
 */
public class AuthResponse {
    // Chưa hiện thực.
}
