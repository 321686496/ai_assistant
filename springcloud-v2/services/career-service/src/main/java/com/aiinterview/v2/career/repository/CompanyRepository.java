package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Company;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CompanyRepository extends JpaRepository<Company, String> {

    List<Company> findByUserIdOrderByCreatedAtDesc(String userId);

    Optional<Company> findByIdAndUserId(String id, String userId);

    List<Company> findByIsGlobalTrueOrderByNameAsc();

    Optional<Company> findByNameAndUserId(String name, String userId);

    Optional<Company> findByNameAndIsGlobalTrue(String name);

    Optional<Company> findByIdAndIsGlobalTrue(String id);
}
