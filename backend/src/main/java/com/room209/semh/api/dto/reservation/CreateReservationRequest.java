package com.room209.semh.api.dto.reservation;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC06, UC07, UC13.
 *
 * TÁC DỤNG
 * Mô tả dữ liệu đầu vào cho UC06, UC07, UC13.
 *
 * FLOW DỰ KIẾN
 * HTTP -> DTO -> validation -> controller -> service; mapper chuyển response sau xử lý.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực thay lớp trống bằng record/class có kiểu dữ liệu rõ; thêm Bean Validation và kiểm tra chéo
 * trường. Tách request theo đặt xe/tức thời/tương lai khi hiện thực; principal xác định chủ; kiểm tra loại
 * tương ứng tài nguyên.
 *
 * Trường dự kiến (mới là hướng dẫn, chưa có field):
 * commandId, reservationType, vehicleId hoặc parkingSpaceId, hubId, startTime/endTime,
 * expectedResourceVersion, expectedAllocationVersion
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class CreateReservationRequest {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
