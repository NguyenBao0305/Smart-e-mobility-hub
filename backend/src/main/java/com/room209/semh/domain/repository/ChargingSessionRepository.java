package com.room209.semh.domain.repository;

import com.room209.semh.common.enums.ChargingSessionStatus;
import com.room209.semh.domain.entity.ChargingSession;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Collection;
import java.util.Optional;
import java.util.List;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.OffsetDateTime;

public interface ChargingSessionRepository extends JpaRepository<ChargingSession, Long> {
    Optional<ChargingSession> findByCodeIgnoreCase(String code);
    boolean existsByUserIdAndStatusIn(Long userId, Collection<ChargingSessionStatus> statuses);
    boolean existsByChargingPointIdAndStatusIn(Long chargingPointId, Collection<ChargingSessionStatus> statuses);
    boolean existsByVehicleIdAndStatusIn(Long vehicleId, Collection<ChargingSessionStatus> statuses);
    boolean existsByChargingPointId(Long chargingPointId);
    boolean existsByHubId(Long hubId);
    List<ChargingSession> findByUserIdOrderByQueuedAtDesc(Long userId);
    Optional<ChargingSession> findFirstByVehicleIdAndStatusIn(Long vehicleId, Collection<ChargingSessionStatus> statuses);
    List<ChargingSession> findByStatus(ChargingSessionStatus status);
    Optional<ChargingSession> findFirstByChargingPointIdAndStatusOrderByEndedAtDesc(Long pointId,ChargingSessionStatus status);
    boolean existsByRecoveryOfSessionId(Long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ChargingSession s where s.id=:id")
    Optional<ChargingSession> findForUpdate(@Param("id") Long id);
    @Query("select s from ChargingSession s where s.vehicle.id=:vehicleId and s.status in ('Scheduled','Active','Paused') and s.scheduledStartTime < :endTime and :startTime < s.scheduledEndTime")
    List<ChargingSession> findVehicleOverlaps(@Param("vehicleId") Long vehicleId,@Param("startTime") OffsetDateTime start,@Param("endTime") OffsetDateTime end);
}
