package com.room209.semh.domain.repository;

import com.room209.semh.domain.entity.Hub;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface HubRepository extends JpaRepository<Hub, Long> {
    Optional<Hub> findByCodeIgnoreCase(String code);
    boolean existsByCodeIgnoreCase(String code);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from Hub h where h.id = :id")
    Optional<Hub> findForUpdate(@Param("id") Long id);
}
