package com.room209.semh.service;

import static com.room209.semh.common.Db.*;

import com.room209.semh.api.dto.common.PageResponse;
import com.room209.semh.api.dto.monitoring.MonitoringResponse.Metric;
import com.room209.semh.common.*;
import java.time.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class AlertService {
  private final Db db;
  private final MonitoringService monitoring;
  private final AuditService audit;
  private final Clock clock;

  public AlertService(Db db, MonitoringService monitoring, AuditService audit, Clock clock) {
    this.db = db;
    this.monitoring = monitoring;
    this.audit = audit;
    this.clock = clock;
  }

  @Transactional
  public void evaluate() {
    db.lockNetwork();
    var config = db.row("select * from system_configs where id=1 for share");
    var snapshot = monitoring.overview(null);
    for (var hub : snapshot.hubs()) {
      evaluate(hub.hubId(), "PARKING", hub.parking(), config);
      evaluate(hub.hubId(), "CHARGING", hub.charging(), config);
    }
  }

  private void evaluate(
      long hub, String category, Metric metric, java.util.Map<String, Object> config) {
    if (metric.percent() == null) return;
    var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    var threshold = decimal(config, "capacity_threshold_percent");
    boolean fallback = !config.get("forecasting_strategy").equals("ThresholdBased");
    if (metric.percent().compareTo(threshold) >= 0) {
      var created =
          db.rows(
              "insert into"
                  + " operational_alerts(hub_id,resource_category,occupancy_percent,threshold_percent,evaluation_mode,is_fallback,config_version,created_at,last_evaluated_at)"
                  + " values (?,?,?,?,'CURRENT',?,?,?,?) on conflict(hub_id,resource_category)"
                  + " where status='OPEN' do nothing returning id",
              hub,
              category,
              metric.percent(),
              threshold,
              fallback,
              config.get("config_version"),
              now,
              now);
      if (!created.isEmpty()) audit.notifyAfterCommit("ALERT_OPEN", created.getFirst().get("id"));
      else
        db.jdbc.update(
            "update operational_alerts set"
                + " occupancy_percent=?,threshold_percent=?,is_fallback=?,config_version=?,last_evaluated_at=?"
                + " where hub_id=? and resource_category=? and status='OPEN'",
            metric.percent(),
            threshold,
            fallback,
            config.get("config_version"),
            now,
            hub,
            category);
    } else
      db.jdbc.update(
          "update operational_alerts set status='RESOLVED',resolved_at=?,last_evaluated_at=? where"
              + " hub_id=? and resource_category=? and status='OPEN'",
          now,
          now,
          hub,
          category);
  }

  @Transactional(readOnly = true)
  public Object list(Long hub, String category, String status, int page, int size) {
    return PageResponse.of(
        db
            .rows(
                "select * from operational_alerts where (?::bigint is null or hub_id=?) and"
                    + " (?::varchar is null or resource_category=?) and (?::varchar is null or"
                    + " status=?) order by created_at desc,id desc",
                hub,
                hub,
                category,
                category,
                status,
                status)
            .stream()
            .map(Views::alert)
            .toList(),
        page,
        size);
  }
}
