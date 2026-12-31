package com.aiinterview.v2.payment.repository;

import com.aiinterview.v2.payment.entity.Order;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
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

    @Query(value = """
            select cast(cast(timezone('Asia/Shanghai', paid_at) as date) as text), count(*), sum(amount_cents)
            from payment.orders where status = :status and paid_at >= :start and paid_at < :end
            group by 1
            """, nativeQuery = true)
    List<Object[]> dailyPayments(@Param("status") String status, @Param("start") Instant start,
                                 @Param("end") Instant end);

    @Query("select coalesce(sum(o.amountCents), 0) from Order o where o.status = :status")
    long sumAmountCentsByStatus(@Param("status") String status);
}
