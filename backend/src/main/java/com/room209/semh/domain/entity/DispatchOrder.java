package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.DispatchOrderStatus;
import jakarta.persistence.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "dispatch_orders")
public class DispatchOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_hub_id", nullable = false)
    private Hub sourceHub;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "target_hub_id", nullable = false)
    private Hub targetHub;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "operator_id", nullable = false)
    private User operator;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recommendation_id", unique = true)
    private SimulationRecommendation recommendation;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DispatchOrderStatus status = DispatchOrderStatus.COMPLETED;

    @Column(name = "vehicle_count", nullable = false)
    private Integer vehicleCount;

    @Column(columnDefinition = "TEXT")
    private String note;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public Hub getSourceHub() { return sourceHub; }
    public void setSourceHub(Hub sourceHub) { this.sourceHub = sourceHub; }
    public Hub getTargetHub() { return targetHub; }
    public void setTargetHub(Hub targetHub) { this.targetHub = targetHub; }
    public User getOperator() { return operator; }
    public void setOperator(User operator) { this.operator = operator; }
    public SimulationRecommendation getRecommendation() { return recommendation; }
    public void setRecommendation(SimulationRecommendation recommendation) { this.recommendation = recommendation; }
    public DispatchOrderStatus getStatus() { return status; }
    public void setStatus(DispatchOrderStatus status) { this.status = status; }
    public Integer getVehicleCount() { return vehicleCount; }
    public void setVehicleCount(Integer vehicleCount) { this.vehicleCount = vehicleCount; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
}