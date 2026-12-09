package com.aiinterview.v2.payment.repository;

import com.aiinterview.v2.payment.entity.Order;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, String> {

    /**
     * 回调与取消共用行级锁，避免同一订单被并发处理。
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findForUpdate(@Param("id") String id);

    List<Order> findByUserIdOrderByCreatedAtDesc(String userId);

    List<Order> findAllByOrderByCreatedAtDesc();

    long countByStatus(String status);

    @Query("select coalesce(sum(o.amountCents), 0) from Order o where o.status = :status")
    long sumAmountCentsByStatus(@Param("status") String status);
}
