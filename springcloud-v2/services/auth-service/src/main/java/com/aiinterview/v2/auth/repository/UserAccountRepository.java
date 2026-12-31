package com.aiinterview.v2.auth.repository;

import com.aiinterview.v2.auth.entity.UserAccount;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface UserAccountRepository extends JpaRepository<UserAccount, String> {

    Optional<UserAccount> findByEmail(String email);

    boolean existsByEmail(String email);

    long countByRoleIgnoreCase(String role);

    @Query("""
            select a from UserAccount a where lower(a.email) like :term escape '!'
                or lower(a.nickname) like :term escape '!'
            """)
    Page<UserAccount> searchForAdministration(@Param("term") String term, Pageable pageable);
}
