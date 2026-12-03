package com.room209.semh.api.dto.catalog;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC04, UC05.
 *
 * TÁC DỤNG
 * Mô tả dữ liệu trả về của UC04, UC05.
 *
 * FLOW DỰ KIẾN
 * Entity/snapshot trong service -> DTO đã lọc -> controller -> JSON.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực thay lớp trống bằng record/class có kiểu dữ liệu rõ; không trả entity JPA trực tiếp. Tách
 * DTO con khi chốt contract; không serialize entity LAZY hoặc đồng nhất status với availableForPickup.
 *
 * Trường dự kiến (mới là hướng dẫn, chưa có field):
 * Hub/vehicle/parking/point summaries, batteryLevel nullable, dataQuality, observedAt, resourceVersion,
 * allocationVersion
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class CatalogResponse {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
