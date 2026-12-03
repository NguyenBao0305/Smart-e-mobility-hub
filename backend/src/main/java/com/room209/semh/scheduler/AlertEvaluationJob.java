package com.room209.semh.scheduler;

import com.room209.semh.service.AlertService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "semh.jobs-enabled", havingValue = "true", matchIfMissing = true)
public class AlertEvaluationJob {
  private final AlertService alerts;

  public AlertEvaluationJob(AlertService alerts) {
    this.alerts = alerts;
  }

  @Scheduled(fixedDelayString = "${semh.alert-interval:2000}")
  public void evaluate() {
    try {
      alerts.evaluate();
    } catch (Exception e) {
      org.slf4j.LoggerFactory.getLogger(getClass()).error("Alert evaluation failed", e);
    }
  }
}
