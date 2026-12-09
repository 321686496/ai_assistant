package com.aiinterview.v2.user.repository;

import com.aiinterview.v2.user.entity.QuotaOperation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QuotaOperationRepository extends JpaRepository<QuotaOperation, String> {
}
