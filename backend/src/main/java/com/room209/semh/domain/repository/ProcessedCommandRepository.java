package com.room209.semh.domain.repository;

import com.room209.semh.domain.entity.ProcessedCommand;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface ProcessedCommandRepository extends JpaRepository<ProcessedCommand, Long> {
    Optional<ProcessedCommand> findByActorUserIdAndActionTypeAndCommandId(
            Long actorUserId, String actionType, String commandId
    );
}