package com.aiinterview.v2.payment.repository;

import com.aiinterview.v2.payment.entity.CallbackEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CallbackEventRepository extends JpaRepository<CallbackEvent, String> {
}
