package com.room209.semh.api.dto.admin;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC24.
 *
 * TÁC DỤNG
 * Mô tả dữ liệu đầu vào cho UC24.
 *
 * FLOW DỰ KIẾN
 * HTTP -> DTO -> validation -> controller -> service; mapper chuyển response sau xử lý.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực thay lớp trống bằng record/class có kiểu dữ liệu rõ; thêm Bean Validation và kiểm tra chéo
 * trường. Tách create/update/space/decommission khi chốt; không coi parkingCapacity là availability.
 *
 * Trường dự kiến (mới là hướng dẫn, chưa có field):
 * code, name, location, parkingCapacity, maxPowerLimitKw, expectedVersion; parkingSpace code khi quản lý ô
 * đỗ
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class HubRequest {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
