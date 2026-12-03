package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.RecommendationPriority;
import com.room209.semh.common.enums.RecommendationStatus;
import com.room209.semh.common.enums.RecommendationType;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.OffsetDateTime;

@Entity
@Table(name = "simulation_recommendations")
public class SimulationRecommendation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "run_id", nullable = false)
    private SimulationRun run;

    @Enumerated(EnumType.STRING)
    @Column(name = "recommendation_type", nullable = false, length = 30)
    private RecommendationType recommendationType;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority_level", nullable = false, length = 20)
    private RecommendationPriority priorityLevel;

    @Column(nullable = false, length = 200)
    private String title;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "action_payload", nullable = false, columnDefinition = "jsonb")
    private String actionPayload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RecommendationStatus status = RecommendationStatus.PENDING;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "applied_by_operator_id")
    private User appliedByOperator;

    @Column(name = "applied_at")
    private OffsetDateTime appliedAt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "applied_result_json", columnDefinition = "jsonb")
    private String appliedResultJson;

    @Version
    @Column(nullable = false)
    private Long version = 0L;

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public SimulationRun getRun() { return run; }
    public void setRun(SimulationRun run) { this.run = run; }
    public RecommendationType getRecommendationType() { return recommendationType; }
    public void setRecommendationType(RecommendationType recommendationType) { this.recommendationType = recommendationType; }
    public RecommendationPriority getPriorityLevel() { return priorityLevel; }
    public void setPriorityLevel(RecommendationPriority priorityLevel) { this.priorityLevel = priorityLevel; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getActionPayload() { return actionPayload; }
    public void setActionPayload(String actionPayload) { this.actionPayload = actionPayload; }
    public RecommendationStatus getStatus() { return status; }
    public void setStatus(RecommendationStatus status) { this.status = status; }
    public User getAppliedByOperator() { return appliedByOperator; }
    public void setAppliedByOperator(User appliedByOperator) { this.appliedByOperator = appliedByOperator; }
    public OffsetDateTime getAppliedAt() { return appliedAt; }
    public void setAppliedAt(OffsetDateTime appliedAt) { this.appliedAt = appliedAt; }
    public String getAppliedResultJson() { return appliedResultJson; }
    public void setAppliedResultJson(String appliedResultJson) { this.appliedResultJson = appliedResultJson; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}