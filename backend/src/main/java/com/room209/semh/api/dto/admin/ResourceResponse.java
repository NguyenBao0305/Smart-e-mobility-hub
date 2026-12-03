package com.room209.semh.api.dto.admin;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC25.
 *
 * TÁC DỤNG
 * Mô tả dữ liệu trả về của UC25.
 *
 * FLOW DỰ KIẾN
 * Entity/snapshot trong service -> DTO đã lọc -> controller -> JSON.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực thay lớp trống bằng record/class có kiểu dữ liệu rõ; không trả entity JPA trực tiếp. Tách
 * DTO theo loại tài nguyên; biểu diễn NOT_VERIFIED rõ, không hứa đã sẵn sàng sử dụng.
 *
 * Trường dự kiến (mới là hướng dẫn, chưa có field):
 * id, code, type, readiness, status, statusReason, hub, resourceVersion, allocationVersion
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class ResourceResponse {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
