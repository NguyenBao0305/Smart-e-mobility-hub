package com.room209.semh.api.dto.trip;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC09.
 *
 * TÁC DỤNG
 * Dữ liệu trả xe theo route /trips/return.
 *
 * FLOW DỰ KIẾN
 * tripId, commandId, destinationHubId, parkingSpaceId, expectedTripVersion, expectedResourceVersion,
 * expectedAllocationVersion -> TripService.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Nhánh Operator trả hộ chủ Inactive có thêm reason bắt buộc và kiểm tra role riêng.
 * Khi hiện thực kiểm tra chủ Trip và chỗ đích. Pin do telemetry, không tin client; thất bại trả xe giữ Trip
 * Active, lỗi UC10 sau commit không mở lại Trip.
 *
 * THIẾT KẾ ĐÃ CHỐT: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Chưa có field/method/annotation thực thi; tên lớp trống không có nghĩa chức năng đã chạy.
 */
public class ReturnVehicleRequest {
    // Chưa hiện thực.
}
