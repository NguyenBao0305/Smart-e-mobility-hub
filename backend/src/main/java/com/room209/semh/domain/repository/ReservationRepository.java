package com.room209.semh.domain.repository;

import com.room209.semh.common.enums.ReservationStatus;
import com.room209.semh.domain.entity.Reservation;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Collection;
import java.util.Optional;
import java.util.List;
import java.time.OffsetDateTime;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {
    Optional<Reservation> findByCodeIgnoreCase(String code);
    boolean existsByUserIdAndStatusIn(Long userId, Collection<ReservationStatus> statuses);
    boolean existsByUserIdAndReservationTypeInAndStatusIn(Long userId, Collection<com.room209.semh.common.enums.ReservationType> types, Collection<ReservationStatus> statuses);
    boolean existsByHubIdAndStatusIn(Long hubId, Collection<ReservationStatus> statuses);
    boolean existsByVehicleIdAndStatusIn(Long vehicleId, Collection<ReservationStatus> statuses);
    boolean existsByVehicleIdAndReservationTypeInAndStatusIn(Long vehicleId, Collection<com.room209.semh.common.enums.ReservationType> types, Collection<ReservationStatus> statuses);
    List<Reservation> findByUserIdOrderByCreatedAtDesc(Long userId);
    List<Reservation> findByStatusAndExpiresAtBefore(ReservationStatus status, OffsetDateTime now);
    List<Reservation> findByReservationTypeAndStatusAndEndTimeBefore(
            com.room209.semh.common.enums.ReservationType reservationType,
            ReservationStatus status,
            OffsetDateTime now);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id")
    Optional<Reservation> findForUpdate(@Param("id") Long id);

    @Query("""
        select case when count(r) > 0 then true else false end
        from Reservation r
        where r.vehicle.id = :vehicleId
          and r.status in :statuses
          and r.startTime < :end
          and r.endTime > :start
        """)
    boolean existsOverlappingVehicleReservation(
            @Param("vehicleId") Long vehicleId,
            @Param("statuses") Collection<ReservationStatus> statuses,
            @Param("start") OffsetDateTime start,
            @Param("end") OffsetDateTime end);
}
