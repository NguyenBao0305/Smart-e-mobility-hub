package com.room209.semh.api.dto.admin;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC24.
 *
 * TÁC DỤNG
 * Mô tả dữ liệu trả về của UC24.
 *
 * FLOW DỰ KIẾN
 * Entity/snapshot trong service -> DTO đã lọc -> controller -> JSON.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực thay lớp trống bằng record/class có kiểu dữ liệu rõ; không trả entity JPA trực tiếp. Chỉ
 * trả trường theo quyền; không dùng cùng response động của monitoring nếu thiếu snapshot.
 *
 * Trường dự kiến (mới là hướng dẫn, chưa có field):
 * id, code, name, location, capacity, maxPowerLimitKw, operationalStatus, version, parkingSpaces khi cần
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class HubResponse {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
