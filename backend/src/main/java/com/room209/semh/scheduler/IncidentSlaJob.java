package com.room209.semh.scheduler;

import com.room209.semh.service.IncidentService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "semh.jobs-enabled", havingValue = "true", matchIfMissing = true)
public class IncidentSlaJob {
  private final IncidentService service;

  public IncidentSlaJob(IncidentService service) {
    this.service = service;
  }

  @Scheduled(fixedDelayString = "${semh.sla-interval:1000}")
  public void evaluate() {
    try {
      service.evaluateSla();
    } catch (Exception e) {
      org.slf4j.LoggerFactory.getLogger(getClass()).error("SLA evaluation failed", e);
    }
  }
}
