package com.room209.semh.domain.repository;

import com.room209.semh.domain.entity.DispatchOrder;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DispatchOrderRepository extends JpaRepository<DispatchOrder, Long> {
}