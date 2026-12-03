package com.room209.semh.api.dto.trip;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC08.
 *
 * TÁC DỤNG
 * Mô tả dữ liệu đầu vào cho UC08.
 *
 * FLOW DỰ KIẾN
 * HTTP -> DTO -> validation -> controller -> service; mapper chuyển response sau xử lý.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực thay lớp trống bằng record/class có kiểu dữ liệu rõ; thêm Bean Validation và kiểm tra chéo
 * trường. Không bắt buộc reservationCode khi nhận trực tiếp; service vẫn tạo implicit reservation và kiểm
 * tra pin/khóa.
 *
 * Trường dự kiến (mới là hướng dẫn, chưa có field):
 * commandId, vehicleCode, reservationCode tùy nhánh, expectedResourceVersion, expectedAllocationVersion
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class PickupVehicleRequest {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
