package com.room209.semh.domain.repository;

import com.room209.semh.common.enums.ParkingSpaceStatus;
import com.room209.semh.domain.entity.ParkingSpace;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

public interface ParkingSpaceRepository extends JpaRepository<ParkingSpace, Long> {
    Optional<ParkingSpace> findByCodeIgnoreCase(String code);
    List<ParkingSpace> findByHubIdOrderByCodeAsc(Long hubId);
    long countByHubId(Long hubId);
    long countByHubIdAndStatusNot(Long hubId, ParkingSpaceStatus status);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ParkingSpace p where p.id = :id")
    Optional<ParkingSpace> findForUpdate(@Param("id") Long id);
}