package com.room209.semh.scheduler;

import com.room209.semh.common.Db;
import com.room209.semh.service.ChargingService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "semh.jobs-enabled", havingValue = "true", matchIfMissing = true)
public class ChargingSchedulingJob {
  private final ChargingService charging;
  private final Db db;
  private final java.time.Clock clock;

  public ChargingSchedulingJob(ChargingService charging, Db db, java.time.Clock clock) {
    this.charging = charging;
    this.db = db;
    this.clock = clock;
  }

  @Scheduled(fixedDelayString = "${semh.charging-cycle:300000}")
  public void priorities() {
    try {
      charging.recalculateQueue();
    } catch (Exception e) {
      org.slf4j.LoggerFactory.getLogger(getClass()).error("Charging cycle failed", e);
    }
  }

  @Scheduled(fixedDelayString = "${semh.hub-scan-interval:30000}", initialDelay = 8000)
  public void scanHubs() {
    try {
      charging.scanHubsForCharging();
    } catch (Exception e) {
      org.slf4j.LoggerFactory.getLogger(getClass()).warn("Hub charging scan deferred: {}", e.getMessage());
    }
  }

  @Scheduled(fixedDelayString = "${semh.lifecycle-interval:1000}")
  public void lifecycle() {
    var now = java.time.OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    try {
      charging.pullForwardScheduledSessions(now);
    } catch (Exception e) {
      org.slf4j.LoggerFactory.getLogger(getClass()).warn("Pull forward deferred: {}", e.getMessage());
    }
    for (var row :
        db.rows(
            "select id from charging_sessions where status in('Scheduled','Active','Paused') order"
                + " by id"))
      try {
        charging.reconcile(Db.id(row, "id"));
      } catch (Exception e) {
        org.slf4j.LoggerFactory.getLogger(getClass())
            .warn("Session {} deferred: {}", row.get("id"), e.getMessage());
      }
  }
}
