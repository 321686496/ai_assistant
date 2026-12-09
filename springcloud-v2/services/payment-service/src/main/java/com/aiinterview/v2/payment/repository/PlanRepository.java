package com.aiinterview.v2.payment.repository;

import com.aiinterview.v2.payment.entity.Plan;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PlanRepository extends JpaRepository<Plan, String> {

    List<Plan> findByActiveTrueOrderBySortAsc();
}
