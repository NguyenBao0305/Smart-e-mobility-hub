package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.ConnectorType;
import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "vehicle_types")
public class VehicleType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "battery_capacity_kwh", nullable = false, precision = 6, scale = 2)
    private BigDecimal batteryCapacityKwh;

    @Enumerated(EnumType.STRING)
    @Column(name = "supported_connector", nullable = false, length = 30)
    private ConnectorType supportedConnector = ConnectorType.STANDARD;

    @Column(name = "max_charging_power_kw", nullable = false, precision = 6, scale = 2)
    private BigDecimal maxChargingPowerKw;

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public BigDecimal getBatteryCapacityKwh() { return batteryCapacityKwh; }
    public void setBatteryCapacityKwh(BigDecimal batteryCapacityKwh) { this.batteryCapacityKwh = batteryCapacityKwh; }
    public ConnectorType getSupportedConnector() { return supportedConnector; }
    public void setSupportedConnector(ConnectorType supportedConnector) { this.supportedConnector = supportedConnector; }
    public BigDecimal getMaxChargingPowerKw() { return maxChargingPowerKw; }
    public void setMaxChargingPowerKw(BigDecimal maxChargingPowerKw) { this.maxChargingPowerKw = maxChargingPowerKw; }
}