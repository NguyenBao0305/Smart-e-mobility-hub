package com.room209.semh.api.dto.trip;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC08, UC09, UC12.
 *
 * TÁC DỤNG
 * Mô tả dữ liệu trả về của UC08, UC09, UC12.
 *
 * FLOW DỰ KIẾN
 * Entity/snapshot trong service -> DTO đã lọc -> controller -> JSON.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực thay lớp trống bằng record/class có kiểu dữ liệu rõ; không trả entity JPA trực tiếp. Lỗi
 * yêu cầu sạc có thể hiển thị riêng trong khi Trip vẫn Completed; không tự thêm biểu phí chưa chốt.
 *
 * Trường dự kiến (mới là hướng dẫn, chưa có field):
 * id, code, status, source/destination, startedAt/endedAt, battery levels, durationMinutes,
 * autoChargingTriggered/error
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class TripResponse {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
