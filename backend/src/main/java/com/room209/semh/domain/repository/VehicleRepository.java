package com.room209.semh.domain.repository;

import com.room209.semh.domain.entity.Vehicle;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VehicleRepository extends JpaRepository<Vehicle, Long> {
    Optional<Vehicle> findByCodeIgnoreCase(String code);
    boolean existsByCodeIgnoreCase(String code);
    boolean existsByLicensePlateIgnoreCase(String licensePlate);
    long countByVehicleTypeId(Long vehicleTypeId);
    long countByCurrentHubId(Long hubId);
    List<Vehicle> findByCurrentHubIdOrderByCodeAsc(Long hubId);
    List<Vehicle> findByOwnerUserIdOrderByCodeAsc(Long userId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Vehicle v where v.id=:id")
    Optional<Vehicle> findForUpdate(@Param("id") Long id);
}
