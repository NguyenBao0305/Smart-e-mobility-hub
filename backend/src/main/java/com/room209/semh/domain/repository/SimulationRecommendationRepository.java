package com.room209.semh.domain.repository;

import com.room209.semh.domain.entity.SimulationRecommendation;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.List;

public interface SimulationRecommendationRepository extends JpaRepository<SimulationRecommendation, Long> {
    Optional<SimulationRecommendation> findByCodeIgnoreCase(String code);
    List<SimulationRecommendation> findByRunIdOrderByIdAsc(Long runId);
}
