package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.OnboardingPlan;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface OnboardingPlanRepository extends JpaRepository<OnboardingPlan, String> {

    Optional<OnboardingPlan> findByApplicationId(String applicationId);

    boolean existsByApplicationId(String applicationId);
}
