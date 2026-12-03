package com.room209.semh.domain.repository;

import com.room209.semh.domain.entity.VehicleType;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface VehicleTypeRepository extends JpaRepository<VehicleType, Long> {
    Optional<VehicleType> findByCodeIgnoreCase(String code);
    boolean existsByCodeIgnoreCase(String code);
}