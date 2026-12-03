package com.room209.semh.api.dto.reservation;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC11.
 *
 * TÁC DỤNG
 * Mô tả dữ liệu đầu vào cho UC11.
 *
 * FLOW DỰ KIẾN
 * HTTP -> DTO -> validation -> controller -> service; mapper chuyển response sau xử lý.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực thay lớp trống bằng record/class có kiểu dữ liệu rõ; thêm Bean Validation và kiểm tra chéo
 * trường. id đặt chỗ lấy từ path; không nhận ownerUserId từ body; chủ được kiểm tra trước idempotency.
 *
 * Trường dự kiến (mới là hướng dẫn, chưa có field):
 * commandId, expectedVersion, reason nếu nghiệp vụ yêu cầu
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class CancelReservationRequest {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
