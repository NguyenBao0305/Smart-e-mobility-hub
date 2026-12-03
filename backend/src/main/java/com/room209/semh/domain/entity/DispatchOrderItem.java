package com.room209.semh.domain.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "dispatch_order_items")
public class DispatchOrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "dispatch_order_id", nullable = false)
    private DispatchOrder dispatchOrder;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicle_id", nullable = false)
    private Vehicle vehicle;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_space_id")
    private ParkingSpace sourceSpace;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_space_id")
    private ParkingSpace targetSpace;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "allocation_id", nullable = false)
    private ResourceAllocation allocation;

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public DispatchOrder getDispatchOrder() { return dispatchOrder; }
    public void setDispatchOrder(DispatchOrder dispatchOrder) { this.dispatchOrder = dispatchOrder; }
    public Vehicle getVehicle() { return vehicle; }
    public void setVehicle(Vehicle vehicle) { this.vehicle = vehicle; }
    public ParkingSpace getSourceSpace() { return sourceSpace; }
    public void setSourceSpace(ParkingSpace sourceSpace) { this.sourceSpace = sourceSpace; }
    public ParkingSpace getTargetSpace() { return targetSpace; }
    public void setTargetSpace(ParkingSpace targetSpace) { this.targetSpace = targetSpace; }
    public ResourceAllocation getAllocation() { return allocation; }
    public void setAllocation(ResourceAllocation allocation) { this.allocation = allocation; }
}