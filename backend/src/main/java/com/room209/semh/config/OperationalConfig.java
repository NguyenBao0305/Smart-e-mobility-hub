package com.room209.semh.config;

import com.room209.semh.domain.policy.MetricsPolicy;
import java.time.Clock;
import org.springframework.context.annotation.*;

@Configuration
public class OperationalConfig {
  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  public MetricsPolicy metricsPolicy(
      Clock clock,
      @org.springframework.beans.factory.annotation.Value("${semh.freshness:PT10M}")
          java.time.Duration freshness) {
    return new MetricsPolicy(clock, freshness);
  }
}
