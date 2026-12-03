package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.ForecastingStrategyType;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "system_configs")
public class SystemConfig {

  @Id
  private Integer id = 1;

  @Column(name = "reservation_timeout_minutes", nullable = false)
  private Integer reservationTimeoutMinutes = 60;

  @Column(name = "capacity_threshold_percent", nullable = false)
  private Integer capacityThresholdPercent = 50;

  @Column(name = "high_threshold_percent", nullable = false)
  private Integer highThresholdPercent = 40;

  @Column(name = "grace_period_minutes", nullable = false)
  private Integer gracePeriodMinutes = 15;

  @Column(name = "battery_weight", nullable = false, precision = 4, scale = 2)
  private BigDecimal batteryWeight = new BigDecimal("0.50");

  @Column(name = "urgency_weight", nullable = false, precision = 4, scale = 2)
  private BigDecimal urgencyWeight = new BigDecimal("0.30");

  @Column(name = "waiting_weight", nullable = false, precision = 4, scale = 2)
  private BigDecimal waitingWeight = new BigDecimal("0.20");

  @Enumerated(EnumType.STRING)
  @Column(name = "forecasting_strategy", nullable = false, length = 40)
  private ForecastingStrategyType forecastingStrategy = ForecastingStrategyType.ThresholdBased;

  @Column(name = "testing_demo_enabled", nullable = false)
  private boolean testingDemoEnabled = true;

  @Version
  @Column(name = "config_version", nullable = false)
  private Long configVersion = 1L;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "updated_by")
  private User updatedBy;

  @Column(name = "updated_at", nullable = false)
  private OffsetDateTime updatedAt = OffsetDateTime.now();

  // Getters & Setters
  public Integer getId() {
    return id;
  }

  public void setId(Integer id) {
    this.id = id;
  }

  public Integer getReservationTimeoutMinutes() {
    return reservationTimeoutMinutes;
  }

  public void setReservationTimeoutMinutes(Integer reservationTimeoutMinutes) {
    this.reservationTimeoutMinutes = reservationTimeoutMinutes;
  }

  public Integer getCapacityThresholdPercent() {
    return capacityThresholdPercent;
  }

  public void setCapacityThresholdPercent(Integer capacityThresholdPercent) {
    this.capacityThresholdPercent = capacityThresholdPercent;
  }

  public Integer getHighThresholdPercent() {
    return highThresholdPercent;
  }

  public void setHighThresholdPercent(Integer highThresholdPercent) {
    this.highThresholdPercent = highThresholdPercent;
  }

  public Integer getGracePeriodMinutes() {
    return gracePeriodMinutes;
  }

  public void setGracePeriodMinutes(Integer gracePeriodMinutes) {
    this.gracePeriodMinutes = gracePeriodMinutes;
  }

  public BigDecimal getBatteryWeight() {
    return batteryWeight;
  }

  public void setBatteryWeight(BigDecimal batteryWeight) {
    this.batteryWeight = batteryWeight;
  }

  public BigDecimal getUrgencyWeight() {
    return urgencyWeight;
  }

  public void setUrgencyWeight(BigDecimal urgencyWeight) {
    this.urgencyWeight = urgencyWeight;
  }

  public BigDecimal getWaitingWeight() {
    return waitingWeight;
  }

  public void setWaitingWeight(BigDecimal waitingWeight) {
    this.waitingWeight = waitingWeight;
  }

  public ForecastingStrategyType getForecastingStrategy() {
    return forecastingStrategy;
  }

  public void setForecastingStrategy(ForecastingStrategyType forecastingStrategy) {
    this.forecastingStrategy = forecastingStrategy;
  }

  public boolean isTestingDemoEnabled() {
    return testingDemoEnabled;
  }

  public void setTestingDemoEnabled(boolean testingDemoEnabled) {
    this.testingDemoEnabled = testingDemoEnabled;
  }

  public Long getConfigVersion() {
    return configVersion;
  }

  public void setConfigVersion(Long configVersion) {
    this.configVersion = configVersion;
  }

  public User getUpdatedBy() {
    return updatedBy;
  }

  public void setUpdatedBy(User updatedBy) {
    this.updatedBy = updatedBy;
  }

  public OffsetDateTime getUpdatedAt() {
    return updatedAt;
  }

  public void setUpdatedAt(OffsetDateTime updatedAt) {
    this.updatedAt = updatedAt;
  }
}
