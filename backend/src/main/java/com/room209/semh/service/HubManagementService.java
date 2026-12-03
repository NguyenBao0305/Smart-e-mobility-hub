package com.room209.semh.service;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC24.
 *
 * TÁC DỤNG
 * Quản lý Hub, sức chứa và ô đỗ.
 *
 * FLOW DỰ KIẾN
 * Admin -> validate mã/sức chứa -> kiểm tra tham chiếu và phiên/lịch -> Hub/ParkingSpaceRepository + audit
 * -> commit.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Phân biệt parkingCapacity với số ô thực tế và khả dụng. Không giảm sức chứa hoặc decommission trái
 * lịch/phiên; giữ lịch sử.
 *
 * Phụ thuộc dự kiến: repository/entity hiện có, DTO và policy tương ứng. Chưa có @Service, transaction hay
 * phương thức thực thi.
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class HubManagementService {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
