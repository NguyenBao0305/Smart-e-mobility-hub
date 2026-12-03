package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.SimulationRunStatus;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.OffsetDateTime;

@Entity
@Table(name = "simulation_runs")
public class SimulationRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "run_code", nullable = false, unique = true, length = 40)
    private String runCode;

    @Column(name = "scenario_code", nullable = false, length = 40)
    private String scenarioCode;

    @Column(name = "scenario_name", nullable = false, length = 150)
    private String scenarioName;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "operator_id", nullable = false)
    private User operator;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SimulationRunStatus status = SimulationRunStatus.RUNNING;

    @Column(name = "random_seed", nullable = false)
    private Long randomSeed;

    @Column(name = "base_config_version", nullable = false)
    private Long baseConfigVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "parameters_json", nullable = false, columnDefinition = "jsonb")
    private String parametersJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "timeline_snapshots_json", columnDefinition = "jsonb")
    private String timelineSnapshotsJson;

    @Column(name = "started_at", nullable = false)
    private OffsetDateTime startedAt = OffsetDateTime.now();

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getRunCode() { return runCode; }
    public void setRunCode(String runCode) { this.runCode = runCode; }
    public String getScenarioCode() { return scenarioCode; }
    public void setScenarioCode(String scenarioCode) { this.scenarioCode = scenarioCode; }
    public String getScenarioName() { return scenarioName; }
    public void setScenarioName(String scenarioName) { this.scenarioName = scenarioName; }
    public User getOperator() { return operator; }
    public void setOperator(User operator) { this.operator = operator; }
    public SimulationRunStatus getStatus() { return status; }
    public void setStatus(SimulationRunStatus status) { this.status = status; }
    public Long getRandomSeed() { return randomSeed; }
    public void setRandomSeed(Long randomSeed) { this.randomSeed = randomSeed; }
    public Long getBaseConfigVersion() { return baseConfigVersion; }
    public void setBaseConfigVersion(Long baseConfigVersion) { this.baseConfigVersion = baseConfigVersion; }
    public String getParametersJson() { return parametersJson; }
    public void setParametersJson(String parametersJson) { this.parametersJson = parametersJson; }
    public String getTimelineSnapshotsJson() { return timelineSnapshotsJson; }
    public void setTimelineSnapshotsJson(String timelineSnapshotsJson) { this.timelineSnapshotsJson = timelineSnapshotsJson; }
    public OffsetDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(OffsetDateTime startedAt) { this.startedAt = startedAt; }
    public OffsetDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(OffsetDateTime completedAt) { this.completedAt = completedAt; }
}