package com.room209.semh.domain.repository;

import com.room209.semh.common.enums.TripStatus;
import com.room209.semh.domain.entity.Trip;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.List;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TripRepository extends JpaRepository<Trip, Long> {
    Optional<Trip> findByCodeIgnoreCase(String code);
    boolean existsByUserIdAndStatus(Long userId, TripStatus status);
    boolean existsByVehicleIdAndStatus(Long vehicleId, TripStatus status);
    boolean existsByVehicleId(Long vehicleId);
    boolean existsByStartHubIdOrEndHubId(Long startHubId, Long endHubId);
    List<Trip> findByUserIdOrderByStartedAtDesc(Long userId);
    Optional<Trip> findFirstByVehicleIdOrderByStartedAtDesc(Long vehicleId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Trip t where t.id = :id")
    Optional<Trip> findForUpdate(@Param("id") Long id);
}
