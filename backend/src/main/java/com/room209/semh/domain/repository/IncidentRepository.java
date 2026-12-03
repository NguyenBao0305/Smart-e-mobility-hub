package com.room209.semh.domain.repository;

import com.room209.semh.common.enums.IncidentStatus;
import com.room209.semh.domain.entity.Incident;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Collection;

public interface IncidentRepository extends JpaRepository<Incident, Long> {
    boolean existsByVehicleIdAndStatusIn(Long vehicleId, Collection<IncidentStatus> statuses);
    boolean existsByChargingPointIdAndStatusIn(Long chargingPointId, Collection<IncidentStatus> statuses);
}