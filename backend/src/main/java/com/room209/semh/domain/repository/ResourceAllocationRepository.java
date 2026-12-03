package com.room209.semh.domain.repository;

import com.room209.semh.common.enums.AllocatableResourceType;
import com.room209.semh.common.enums.AllocationStatus;
import com.room209.semh.domain.entity.ResourceAllocation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

public interface ResourceAllocationRepository extends JpaRepository<ResourceAllocation, Long> {

    Optional<ResourceAllocation> findByHoldId(String holdId);

    /**
     * Kiểm tra xung đột khoảng nửa đóng [startTime, endTime):
     * Hai khoảng [A, B) và [C, D) giao nhau khi và chỉ khi A < D AND C < B.
     * Hai khoảng tiếp giáp (B == C hoặc D == A) được phép!
     */
    @Query("""
        SELECT a FROM ResourceAllocation a
        WHERE a.resourceType = :resourceType
          AND a.resourceId = :resourceId
          AND a.status = 'ACTIVE'
          AND a.startTime < :endTime
          AND :startTime < a.endTime
    """)
    List<ResourceAllocation> findOverlappingActiveAllocations(
            @Param("resourceType") AllocatableResourceType resourceType,
            @Param("resourceId") Long resourceId,
            @Param("startTime") OffsetDateTime startTime,
            @Param("endTime") OffsetDateTime endTime
    );

    boolean existsByResourceTypeAndResourceIdAndStatus(
            AllocatableResourceType resourceType,
            Long resourceId,
            AllocationStatus status
    );
}