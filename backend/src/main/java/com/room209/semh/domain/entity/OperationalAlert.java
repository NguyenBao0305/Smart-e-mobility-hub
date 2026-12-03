package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.AlertEvaluationMode;
import com.room209.semh.common.enums.AlertResourceCategory;
import com.room209.semh.common.enums.AlertStatus;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "operational_alerts")
public class OperationalAlert {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "hub_id", nullable = false)
    private Hub hub;

    @Enumerated(EnumType.STRING)
    @Column(name = "resource_category", nullable = false, length = 20)
    private AlertResourceCategory resourceCategory;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AlertStatus status = AlertStatus.OPEN;

    @Column(name = "occupancy_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal occupancyPercent;

    @Column(name = "threshold_percent", nullable = false)
    private Integer thresholdPercent;

    @Enumerated(EnumType.STRING)
    @Column(name = "evaluation_mode", nullable = false, length = 30)
    private AlertEvaluationMode evaluationMode = AlertEvaluationMode.CURRENT;

    @Column(name = "horizon_minutes")
    private Integer horizonMinutes;

    @Column(name = "is_fallback", nullable = false)
    private boolean fallback = false;

    @Column(name = "config_version", nullable = false)
    private Long configVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "resolved_at")
    private OffsetDateTime resolvedAt;

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Hub getHub() { return hub; }
    public void setHub(Hub hub) { this.hub = hub; }
    public AlertResourceCategory getResourceCategory() { return resourceCategory; }
    public void setResourceCategory(AlertResourceCategory resourceCategory) { this.resourceCategory = resourceCategory; }
    public AlertStatus getStatus() { return status; }
    public void setStatus(AlertStatus status) { this.status = status; }
    public BigDecimal getOccupancyPercent() { return occupancyPercent; }
    public void setOccupancyPercent(BigDecimal occupancyPercent) { this.occupancyPercent = occupancyPercent; }
    public Integer getThresholdPercent() { return thresholdPercent; }
    public void setThresholdPercent(Integer thresholdPercent) { this.thresholdPercent = thresholdPercent; }
    public AlertEvaluationMode getEvaluationMode() { return evaluationMode; }
    public void setEvaluationMode(AlertEvaluationMode evaluationMode) { this.evaluationMode = evaluationMode; }
    public Integer getHorizonMinutes() { return horizonMinutes; }
    public void setHorizonMinutes(Integer horizonMinutes) { this.horizonMinutes = horizonMinutes; }
    public boolean isFallback() { return fallback; }
    public void setFallback(boolean fallback) { this.fallback = fallback; }
    public Long getConfigVersion() { return configVersion; }
    public void setConfigVersion(Long configVersion) { this.configVersion = configVersion; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(OffsetDateTime resolvedAt) { this.resolvedAt = resolvedAt; }
}