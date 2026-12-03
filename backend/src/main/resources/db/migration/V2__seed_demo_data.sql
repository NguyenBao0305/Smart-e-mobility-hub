-- ============================================================================
-- Flyway Migration: V2__seed_demo_data.sql
-- Consolidated Clean Seed Data (Balanced Hubs, Realistic Assets & Telemetry)
-- Password mặc định: "Demo@123" (BCrypt hash)
-- ============================================================================

-- 1. Tài khoản người dùng (Khớp màn hình ADM03)
INSERT INTO users (id, email, password_hash, full_name, student_code, role, status, phone_number) VALUES
    (1, 'admin.demo@school.example',    '$2a$10$LaWFIjlK4iUxwyH9mBsixuM/yZy4gjg9E91ppCkjI/PWrDe2RrJ9e', 'Quản trị viên demo', NULL, 'Admin', 'Active', NULL),
    (2, 'operator.demo@school.example', '$2a$10$LaWFIjlK4iUxwyH9mBsixuM/yZy4gjg9E91ppCkjI/PWrDe2RrJ9e', 'Điều hành viên demo', NULL, 'Operator', 'Active', NULL),
    (3, 'student.demo@school.example',  '$2a$10$LaWFIjlK4iUxwyH9mBsixuM/yZy4gjg9E91ppCkjI/PWrDe2RrJ9e', 'Sinh viên demo', '0000001', 'Student', 'Active', NULL),
    (4, 'pev.demo@school.example',      '$2a$10$LaWFIjlK4iUxwyH9mBsixuM/yZy4gjg9E91ppCkjI/PWrDe2RrJ9e', 'Chủ xe demo', '0000002', 'PrivateEVOwner', 'Active', NULL)
ON CONFLICT (email) DO NOTHING;

-- 2. Cấu hình toàn cục Singleton (UC27)
INSERT INTO system_configs (
    id, reservation_timeout_minutes, capacity_threshold_percent, high_threshold_percent,
    grace_period_minutes, battery_weight, urgency_weight, waiting_weight,
    forecasting_strategy, testing_demo_enabled, config_version, updated_by
) VALUES (
    1, 15, 85, 75, 15, 0.50, 0.30, 0.20, 'ThresholdBased', TRUE, 1, 1
) ON CONFLICT (id) DO NOTHING;

-- 3. Danh mục 4 Trạm Hub với tọa độ GPS chuẩn tại ĐHQG-HCM
INSERT INTO hubs (id, code, name, location, parking_capacity, max_power_limit_kw, operational_status, latitude, longitude, last_telemetry_at) VALUES
    (1, 'HUB-A', 'Hub A — Khu ký túc xá B',       'Cổng chính khu B, ký túc xá ĐHQG',          10, 60.00,  'ACTIVE', 10.8824, 106.7825, CURRENT_TIMESTAMP),
    (2, 'HUB-B', 'Hub B — Khu giảng đường H1-H3', 'Cổng khu giảng đường H1-H3',               8,  80.00,  'ACTIVE', 10.8700, 106.8030, CURRENT_TIMESTAMP),
    (3, 'HUB-C', 'Trạm C — Thư viện Trung tâm',   'Khuôn viên Thư viện Trung tâm ĐHQG-HCM',    8,  60.00,  'ACTIVE', 10.8705, 106.7950, CURRENT_TIMESTAMP),
    (4, 'HUB-D', 'Trạm D — Ga Metro & Thể thao',  'Nhà ga Metro số 1 - Khu đô thị ĐHQG-HCM',   10, 100.00, 'ACTIVE', 10.8753, 106.8006, CURRENT_TIMESTAMP)
ON CONFLICT (code) DO NOTHING;

-- 4. Danh mục Loại phương tiện (UC25)
INSERT INTO vehicle_types (id, code, name, battery_capacity_kwh, supported_connector, max_charging_power_kw) VALUES
    (1, 'E_BIKE',     'Xe đạp điện',                        1.20,  'STANDARD', 11.00),
    (2, 'E_SCOOTER',  'Xe máy điện',                        3.50,  'STANDARD', 11.00)
ON CONFLICT (code) DO NOTHING;

-- 5. Ô đỗ xe tại các Hub (Tổng cộng 26 ô đỗ phân bổ đều cho 4 Hub)
INSERT INTO parking_spaces (id, code, hub_id, status, readiness, telemetry_source, last_updated_at) VALUES
    -- HUB-A (8 ô: 5 có xe, 3 ô trống)
    (1,  'P-A01', 1, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (2,  'P-A02', 1, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (3,  'P-A03', 1, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (4,  'P-A04', 1, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (5,  'P-A05', 1, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (6,  'P-A06', 1, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (7,  'P-A07', 1, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (8,  'P-A08', 1, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    -- HUB-B (6 ô: 3 có xe, 3 ô trống)
    (9,  'P-B01', 2, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (10, 'P-B02', 2, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (11, 'P-B03', 2, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (12, 'P-B04', 2, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (13, 'P-B05', 2, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (14, 'P-B06', 2, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    -- HUB-C (6 ô: 3 có xe, 3 ô trống)
    (15, 'P-C01', 3, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (16, 'P-C02', 3, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (17, 'P-C03', 3, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (18, 'P-C04', 3, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (19, 'P-C05', 3, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (20, 'P-C06', 3, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    -- HUB-D (6 ô: 3 có xe, 3 ô trống)
    (21, 'P-D01', 4, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (22, 'P-D02', 4, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (23, 'P-D03', 4, 'Occupied',  'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (24, 'P-D04', 4, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (25, 'P-D05', 4, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP),
    (26, 'P-D06', 4, 'Available', 'VERIFIED', 'SIMULATED', CURRENT_TIMESTAMP)
ON CONFLICT (code) DO NOTHING;

-- 6. Phương tiện điện (15 xe phân bổ hợp lý, pin thực tế, vị trí khớp chính xác)
INSERT INTO vehicles (
    id, code, license_plate, vehicle_type_id, current_hub_id, current_parking_space_id,
    owner_user_id, ownership_type, status, readiness, status_reason,
    battery_level, needs_charging, cable_connected, last_telemetry_at
) VALUES
    -- HUB-A: 5 xe sẵn sàng + 1 xe mới nhập chờ kích hoạt kiểm tra cảm biến
    (2,  'E-025', NULL,         1, 1, 1,    NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      85, FALSE, FALSE, CURRENT_TIMESTAMP),
    (3,  'E-027', NULL,         1, 1, 2,    NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      90, FALSE, FALSE, CURRENT_TIMESTAMP),
    (4,  'E-031', NULL,         2, 1, 3,    NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      75, FALSE, FALSE, CURRENT_TIMESTAMP),
    (8,  'E-045', NULL,         1, 1, 4,    NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      80, FALSE, FALSE, CURRENT_TIMESTAMP),
    (10, 'E-030', NULL,         1, 1, 5,    NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      85, FALSE, FALSE, CURRENT_TIMESTAMP),
    (16, 'E-NEW-01', NULL,      1, 1, NULL, NULL, 'SHARED',  'OutOfService',     'NOT_VERIFIED', 'NOT_VERIFIED',        NULL, FALSE, FALSE, CURRENT_TIMESTAMP),
    -- HUB-B: 3 xe (đều sẵn sàng)
    (1,  'E-023', NULL,         1, 2, 9,    NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      80, FALSE, FALSE, CURRENT_TIMESTAMP),
    (5,  'E-035', NULL,         1, 2, 10,   NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      70, FALSE, FALSE, CURRENT_TIMESTAMP),
    (6,  'E-042', NULL,         2, 2, 11,   NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      65, FALSE, FALSE, CURRENT_TIMESTAMP),
    -- HUB-C: 3 xe (2 sẵn sàng, 1 sự cố khoá thông minh)
    (7,  'E-050', NULL,         1, 3, 15,   NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      60, FALSE, FALSE, CURRENT_TIMESTAMP),
    (9,  'E-019', NULL,         1, 3, 16,   NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      70, FALSE, FALSE, CURRENT_TIMESTAMP),
    (11, 'E-107', NULL,         2, 3, 17,   NULL, 'SHARED',  'OutOfService',     'VERIFIED', 'SMARTLOCK_TIMEOUT_0x48',  45, FALSE, FALSE, CURRENT_TIMESTAMP),
    -- HUB-D: 3 xe (đều sẵn sàng)
    (13, 'E-055', NULL,         1, 4, 21,   NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      95, FALSE, FALSE, CURRENT_TIMESTAMP),
    (14, 'E-058', NULL,         2, 4, 22,   NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      88, FALSE, FALSE, CURRENT_TIMESTAMP),
    (15, 'E-060', NULL,         1, 4, 23,   NULL, 'SHARED',  'Available',        'VERIFIED', 'OK',                      72, FALSE, FALSE, CURRENT_TIMESTAMP),
    -- Xe cá nhân (Xe máy điện)
    (12, 'PEV-09','59X3-123.45',2, NULL,NULL, 4,  'PRIVATE', 'Available',        'VERIFIED', 'OK',                      60, FALSE, FALSE, CURRENT_TIMESTAMP)
ON CONFLICT (code) DO NOTHING;

-- 7. Cổng sạc tại các Hub (Tổng cộng 13 cổng sạc, tất cả đều sẵn sàng cắm sạc)
INSERT INTO charging_points (
    id, code, hub_id, connector_type, max_power_kw, current_power_kw,
    status, readiness, status_reason, cable_connected, connected_vehicle_id, last_telemetry_at
) VALUES
    -- HUB-A (4 cổng Standard + 1 cổng mới lắp đặt chờ kích hoạt)
    (1,  'CP-A01', 1, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    (2,  'CP-A02', 1, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    (3,  'CP-A03', 1, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    (4,  'CP-A04', 1, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    (14, 'CP-NEW-01', 1, 'STANDARD', 11.00, 0.00, 'OutOfService', 'NOT_VERIFIED', 'NOT_VERIFIED', FALSE, NULL, CURRENT_TIMESTAMP),
    -- HUB-B (3 cổng Standard)
    (5,  'CP-B01', 2, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    (6,  'CP-B02', 2, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    (7,  'CP-B03', 2, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    -- HUB-C (3 cổng Standard)
    (8,  'CP-C01', 3, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    (9,  'CP-C02', 3, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    (10, 'CP-C03', 3, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    -- HUB-D (3 cổng Standard)
    (11, 'CP-D01', 4, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    (12, 'CP-D02', 4, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP),
    (13, 'CP-D03', 4, 'STANDARD', 11.00, 0.00, 'Available', 'VERIFIED', 'OK',                   FALSE, NULL, CURRENT_TIMESTAMP)
ON CONFLICT (code) DO NOTHING;

-- 8. Cấp phát tài nguyên (Ban đầu để trống, sinh ra theo phiên sạc thực tế)
-- (Không có cấp phát giữ chỗ sạc ban đầu)

-- 9. Phiên sạc mẫu (Ban đầu để trống hoàn toàn theo yêu cầu người dùng)
-- (Các phiên sạc sẽ được tạo động khi người dùng yêu cầu sạc qua giao diện hoặc tự động sau khi kết thúc chuyến đi)

-- 10. Sự cố vận hành mẫu (Khớp O04: INC-2026-014 trên xe E-107 tại HUB-C)
INSERT INTO incidents (
    id, code, hub_id, vehicle_id, device_type, error_code, severity, status, description, diagnostic_payload
) VALUES (
    1, 'INC-2026-014', 3, 11, 'VEHICLE', 'SMARTLOCK_TIMEOUT_0x48', 'CRITICAL', 'OPEN',
    'Sinh viên báo cáo sau khi quét mã QR nhận xe thì chốt khóa thông minh không mở, phát tiếng bíp báo lỗi 3 lần liên tiếp.',
    '{"actuatorResponse": "TIMEOUT (0x48)", "batteryLevel": 45, "voltage": 52.4}'::jsonb
) ON CONFLICT (code) DO NOTHING;

-- 11. Kịch bản mô phỏng What-if & Khuyến nghị mẫu
INSERT INTO simulation_runs (
    id, run_code, scenario_code, scenario_name, operator_id, status, random_seed, base_config_version,
    parameters_json, timeline_snapshots_json, completed_at
) VALUES (
    1, 'RUN-2026-001', 'DEMAND_SURGE', 'Đột biến khách giờ tan tầm tại Trạm Metro (+60% nhu cầu)',
    2, 'COMPLETED', 20261025, 1,
    '{"duration": 60, "parameters": {"targetHubId": 1, "demandSurgePercent": 60}, "algorithmVersion": "be02-v1"}'::jsonb,
    '{"source": "WHAT_IF", "alerts": [], "timeline": []}'::jsonb,
    CURRENT_TIMESTAMP
) ON CONFLICT (run_code) DO NOTHING;

INSERT INTO simulation_recommendations (
    id, code, run_id, recommendation_type, priority_level, title, action_payload, status
) VALUES (
    1, 'KN-01', 1, 'REDISTRIBUTION', 'HIGH',
    'Điều chuyển trước 2 xe từ Hub A sang Hub B để cân bằng lượng xe khả dụng.',
    '{"sourceHubId": 1, "targetHubId": 2, "vehicleIds": [2, 3], "versions": []}'::jsonb,
    'PENDING'
) ON CONFLICT (code) DO NOTHING;

-- Đồng bộ lại bộ đếm SEQUENCE tự tăng sau khi seed
SELECT setval(pg_get_serial_sequence('users', 'id'), COALESCE((SELECT MAX(id) FROM users), 1));
SELECT setval(pg_get_serial_sequence('hubs', 'id'), COALESCE((SELECT MAX(id) FROM hubs), 1));
SELECT setval(pg_get_serial_sequence('vehicle_types', 'id'), COALESCE((SELECT MAX(id) FROM vehicle_types), 1));
SELECT setval(pg_get_serial_sequence('parking_spaces', 'id'), COALESCE((SELECT MAX(id) FROM parking_spaces), 1));
SELECT setval(pg_get_serial_sequence('vehicles', 'id'), COALESCE((SELECT MAX(id) FROM vehicles), 1));
SELECT setval(pg_get_serial_sequence('charging_points', 'id'), COALESCE((SELECT MAX(id) FROM charging_points), 1));
SELECT setval(pg_get_serial_sequence('resource_allocations', 'id'), COALESCE((SELECT MAX(id) FROM resource_allocations), 1), (SELECT COUNT(*) > 0 FROM resource_allocations));
SELECT setval(pg_get_serial_sequence('reservations', 'id'), COALESCE((SELECT MAX(id) FROM reservations), 1), (SELECT COUNT(*) > 0 FROM reservations));
SELECT setval(pg_get_serial_sequence('trips', 'id'), COALESCE((SELECT MAX(id) FROM trips), 1), (SELECT COUNT(*) > 0 FROM trips));
SELECT setval(pg_get_serial_sequence('charging_sessions', 'id'), COALESCE((SELECT MAX(id) FROM charging_sessions), 1), (SELECT COUNT(*) > 0 FROM charging_sessions));
SELECT setval(pg_get_serial_sequence('incidents', 'id'), COALESCE((SELECT MAX(id) FROM incidents), 1));
SELECT setval(pg_get_serial_sequence('simulation_runs', 'id'), COALESCE((SELECT MAX(id) FROM simulation_runs), 1));
SELECT setval(pg_get_serial_sequence('simulation_recommendations', 'id'), COALESCE((SELECT MAX(id) FROM simulation_recommendations), 1));
