package com.room209.semh.domain.repository;

import com.room209.semh.domain.entity.ChargingPoint;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface ChargingPointRepository extends JpaRepository<ChargingPoint, Long> {
    Optional<ChargingPoint> findByCodeIgnoreCase(String code);
    boolean existsByCodeIgnoreCase(String code);
    long countByHubId(Long hubId);
    List<ChargingPoint> findByHubIdOrderByCodeAsc(Long hubId);
}