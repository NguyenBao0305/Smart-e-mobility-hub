package com.room209.semh.domain.repository;

import com.room209.semh.domain.entity.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
    List<AuditLog> findTop50ByUseCaseCodeOrderByCreatedAtDesc(String useCaseCode);
    List<AuditLog> findTop100ByOrderByCreatedAtDesc();
}