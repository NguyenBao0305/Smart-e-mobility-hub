package com.room209.semh.scheduler;

import com.room209.semh.common.Db;
import com.room209.semh.service.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "semh.jobs-enabled", havingValue = "true", matchIfMissing = true)
public class DemoEventJob {
  private final Db db;
  private final TelemetryService telemetry;
  private final ReservationService reservations;

  public DemoEventJob(Db db, TelemetryService telemetry, ReservationService reservations) {
    this.db = db;
    this.telemetry = telemetry;
    this.reservations = reservations;
  }

  @Scheduled(fixedDelay = 1000)
  public void tick() {
    for (var r :
        db.rows(
            "select id from reservations where status='Confirmed' and expires_at<=now() order by id"
                + " limit 100"))
      try {
        reservations.expire(Db.id(r, "id"));
      } catch (Exception e) {
        org.slf4j.LoggerFactory.getLogger(getClass()).warn("Reservation expiry deferred", e);
      }
  }

  /**
   * Duy trì nhịp tim IoT (IoT Heartbeat) định kỳ 2 phút cho môi trường vận hành/demo.
   * Đảm bảo các phương tiện và cổng sạc sẵn sàng không bị rơi vào trạng thái STALE_DATA ("Thiếu dữ liệu mới")
   * khi chưa có thiết bị IoT phần cứng thật truyền tín hiệu liên tục.
   */
  @Scheduled(fixedDelay = 120000, initialDelay = 10000)
  public void keepAliveTelemetry() {
    try {
      db.jdbc.update(
          "UPDATE vehicles SET last_telemetry_at = NOW() WHERE readiness = 'VERIFIED' AND status <> 'OutOfService'");
      db.jdbc.update(
          "UPDATE hubs SET last_telemetry_at = NOW() WHERE operational_status = 'ACTIVE'");
      db.jdbc.update(
          "UPDATE charging_points SET last_telemetry_at = NOW() WHERE readiness = 'VERIFIED' AND status <> 'OutOfService'");
    } catch (Exception e) {
      org.slf4j.LoggerFactory.getLogger(getClass()).debug("Telemetry heartbeat tick deferred", e);
    }
  }
}
