package com.room209.semh.service;

/*
 * KHUNG HƯỚNG DẪN — CHƯA HIỆN THỰC.
 * Phạm vi: UC04, UC05.
 *
 * TÁC DỤNG
 * Truy vấn Hub/xe và đánh giá khả dụng hiện tại cùng lịch tương lai.
 *
 * FLOW DỰ KIẾN
 * CatalogQuery -> repositories -> ResourceEligibilityPolicy + lịch phân bổ -> CatalogResponse.
 *
 * HƯỚNG DẪN HIỆN THỰC
 * Read-only và phân trang; xe SHARED, đủ pin >=25%, dữ liệu mới, không hold/cáp/sự cố chặn. Unknown không
 * đổi thành 0 hoặc Available.
 *
 * Phụ thuộc dự kiến: repository/entity hiện có, DTO và policy tương ứng. Chưa có @Service, transaction hay
 * phương thức thực thi.
 *
 * Thiết kế đã chốt: backend/BACKEND_DESIGN.md và backend/API_CONTRACT.md.
 * Đối chiếu UC gốc theo ma trận khác biệt trong thiết kế; chưa có API/test thực thi.
 */
public class CatalogService {
    // Chưa khai báo field, constructor, method hoặc annotation thực thi.
}
