package com.aiinterview.v2.user.repository;

import com.aiinterview.v2.user.entity.UserProfile;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UserProfileRepository extends JpaRepository<UserProfile, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from UserProfile p where p.id = :id")
    Optional<UserProfile> findForUpdate(@Param("id") String id);

    @Query("select p from UserProfile p where lower(p.email) like lower(concat('%', :keyword, '%')) "
            + "or lower(p.nickname) like lower(concat('%', :keyword, '%'))")
    Page<UserProfile> search(@Param("keyword") String keyword, Pageable pageable);

    long countByActiveTrue();

    @Query(value = """
            select cast(cast(timezone('Asia/Shanghai', created_at) as date) as text), count(*)
            from account.user_profile where created_at >= :start and created_at < :end
            group by 1
            """, nativeQuery = true)
    List<Object[]> dailyRegistrations(@Param("start") Instant start, @Param("end") Instant end);

    /**
     * 数据库层原子 upsert，避免并发注册/首次访问时产生主键冲突。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "insert into account.user_profile "
            + "(id, email, nickname, plan, quota_minutes, report_credits, resume_parse_credits, is_active, is_admin, created_at, updated_at, version) "
            + "values (:id, :email, :nickname, 'free', :minutes, :credits, :resumeCredits, true, :admin, now(), now(), 0) "
            + "on conflict (id) do update set "
            + "email = case when excluded.email <> '' then excluded.email else account.user_profile.email end, "
            + "nickname = case when excluded.nickname <> '' then excluded.nickname else account.user_profile.nickname end, "
            + "updated_at = now()", nativeQuery = true)
    void upsert(@Param("id") String id, @Param("email") String email, @Param("nickname") String nickname,
                @Param("admin") boolean admin, @Param("minutes") int minutes, @Param("credits") int credits,
                @Param("resumeCredits") int resumeCredits);
}
