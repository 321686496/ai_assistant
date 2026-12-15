package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Offer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface OfferRepository extends JpaRepository<Offer, String> {

    List<Offer> findByApplicationIdAndDeletedFalseOrderByReceivedAtDesc(String applicationId);

    Optional<Offer> findByIdAndApplicationIdAndDeletedFalse(String id, String applicationId);

    List<Offer> findByApplicationIdAndDeletedFalse(String applicationId);

    long countByDeletedFalse();
}
