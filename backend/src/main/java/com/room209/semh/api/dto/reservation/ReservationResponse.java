package com.room209.semh.api.dto.reservation;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC06, UC07, UC11, UC12, UC13.
 *
 * TÁC DỤNG
 * Mô tả dữ liệu trả về của UC06, UC07, UC11, UC12, UC13.
 *
 * FLOW DỰ KIẾN
 * Entity/snapshot trong service -> DTO đã lọc -> controller -> JSON.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực thay lớp trống bằng record/class có kiểu dữ liệu rõ; không trả entity JPA trực tiếp. Phân
 * biệt timeout giữ tức thời với khung giờ tương lai; lịch sử cần phân trang.
 *
 * Trường dự kiến (mới là hướng dẫn, chưa có field):
 * id, code, type, status, tài nguyên, startTime/endTime, expiresAt, version
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class ReservationResponse {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
