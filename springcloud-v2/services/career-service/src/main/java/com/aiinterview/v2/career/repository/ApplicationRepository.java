package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Application;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ApplicationRepository extends JpaRepository<Application, String> {

    List<Application> findByUserIdAndDeletedFalseOrderByUpdatedAtDesc(String userId);

    Optional<Application> findByIdAndUserIdAndDeletedFalse(String id, String userId);

    /** 删除公司/职位/简历前的引用校验。 */
    boolean existsByCompanyIdAndDeletedFalse(String companyId);

    boolean existsByPositionIdAndDeletedFalse(String positionId);

    boolean existsByResumeIdAndDeletedFalse(String resumeId);

    /** 内部统计：全库未删除申请数。 */
    long countByDeletedFalse();
}
