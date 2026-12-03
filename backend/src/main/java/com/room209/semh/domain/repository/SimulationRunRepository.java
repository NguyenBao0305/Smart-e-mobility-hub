package com.room209.semh.domain.repository;

import com.room209.semh.domain.entity.SimulationRun;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface SimulationRunRepository extends JpaRepository<SimulationRun, Long> {
    Optional<SimulationRun> findByRunCodeIgnoreCase(String runCode);
}