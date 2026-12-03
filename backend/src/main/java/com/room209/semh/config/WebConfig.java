package com.room209.semh.config;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: Dùng chung.
 *
 * TÁC DỤNG
 * Quy ước JSON/phân trang và CORS cho frontend.
 *
 * FLOW DỰ KIẾN
 * Vite proxy /api tới 8080 -> cùng origin cho browser; nếu gọi khác origin -> CORS allowlist -> security.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực ưu tiên proxy /api, fetch credentials same-origin; gọi khác origin mới dùng credentials
 * include và allowlist cụ thể. CSRF header lấy từ GET /auth/csrf, lấy lại sau login/logout. Không dùng
 * wildcard với credentials.
 *
 * THIẾT KẾ ĐÃ CHỐT: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Chưa có field/method/annotation thực thi; tên lớp trống không có nghĩa chức năng đã chạy.
 */
public class WebConfig {
    // Chưa hiện thực.
}
