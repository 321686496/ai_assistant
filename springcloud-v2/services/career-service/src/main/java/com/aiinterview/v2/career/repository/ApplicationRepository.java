package com.aiinterview.v2.career.repository;

import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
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

    /**
     * 内部统计：按状态维度的未删除申请数（管道分布）。
     * status 属性是 @Enumerated 字段，参数必须用枚举——传 String 会被 Hibernate 判为类型不匹配。
     */
    long countByStatusAndDeletedFalse(ApplicationStatus status);
}
