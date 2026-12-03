package com.room209.semh.api.dto.catalog;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC04, UC05.
 *
 * TÁC DỤNG
 * Mô tả dữ liệu đầu vào cho UC04, UC05.
 *
 * FLOW DỰ KIẾN
 * HTTP -> DTO -> validation -> controller -> service; mapper chuyển response sau xử lý.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Khi hiện thực thay lớp trống bằng record/class có kiểu dữ liệu rõ; thêm Bean Validation và kiểm tra chéo
 * trường. Chốt tên query, giới hạn size/sort hợp lệ; dữ liệu nhập không tạo quyền giữ.
 *
 * Trường dự kiến (mới là hướng dẫn, chưa có field):
 * hubId, keyword, vehicleType, page, size, bộ lọc khả dụng; chưa có tìm theo GIS/radius trong bản đầu.
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class CatalogQuery {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
