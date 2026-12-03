package com.room209.semh.domain.repository;

import com.room209.semh.domain.entity.TelemetryEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TelemetryEventRepository extends JpaRepository<TelemetryEvent, Long> {
    boolean existsByEventId(String eventId);
}