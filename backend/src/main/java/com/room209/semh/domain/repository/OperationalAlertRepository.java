package com.room209.semh.domain.repository;

import com.room209.semh.common.enums.AlertResourceCategory;
import com.room209.semh.common.enums.AlertStatus;
import com.room209.semh.domain.entity.OperationalAlert;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface OperationalAlertRepository extends JpaRepository<OperationalAlert, Long> {
    Optional<OperationalAlert> findByHubIdAndResourceCategoryAndStatus(
            Long hubId, AlertResourceCategory resourceCategory, AlertStatus status
    );
}