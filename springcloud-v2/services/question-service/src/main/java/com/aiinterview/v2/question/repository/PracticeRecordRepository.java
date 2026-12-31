package com.aiinterview.v2.question.repository;

import com.aiinterview.v2.question.entity.PracticeRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PracticeRecordRepository extends JpaRepository<PracticeRecord, String> {

    List<PracticeRecord> findBySessionIdOrderByAnsweredAtAsc(String sessionId);

    List<PracticeRecord> findBySessionIdInOrderByAnsweredAtDesc(Collection<String> sessionIds);

    /** 归属校验唯一入口：record 必须属于指定会话。 */
    Optional<PracticeRecord> findByIdAndSessionId(String id, String sessionId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PracticeRecord r where r.id = :id and r.sessionId = :sessionId")
    Optional<PracticeRecord> lockRecord(@Param("id") String id, @Param("sessionId") String sessionId);

    @Query("select r.id from PracticeRecord r where r.gradingStatus = 'QUEUED' or "
            + "(r.gradingStatus = 'GRADING' and r.gradingLeaseUntil < :now) order by r.answeredAt, r.id")
    List<String> findClaimableGrading(@Param("now") java.time.Instant now, org.springframework.data.domain.Pageable page);

    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying
    @Query("update PracticeRecord r set r.gradingStatus = 'GRADING', r.gradingLeaseUntil = :lease, "
            + "r.version = r.version + 1 where r.id = :id and (r.gradingStatus = 'QUEUED' or "
            + "(r.gradingStatus = 'GRADING' and r.gradingLeaseUntil < :now))")
    int claimGrading(@Param("id") String id, @Param("now") java.time.Instant now, @Param("lease") java.time.Instant lease);

    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying
    @Query("update PracticeRecord r set r.gradingStatus = :status, r.aiFeedbackJson = :feedback, "
            + "r.gradingLeaseUntil = null, r.version = r.version + 1 where r.id = :id "
            + "and r.gradingStatus = 'GRADING' and r.gradingLeaseUntil = :lease")
    int completeGrading(@Param("id") String id, @Param("lease") java.time.Instant lease,
                        @Param("status") String status, @Param("feedback") String feedback);

    /** 全局热门兜底：按题统计真实作答次数（空作答不计）。row[0]=questionId, row[1]=count。 */
    @Query("select r.questionId, count(r) from PracticeRecord r "
            + "where r.questionId is not null and r.userAnswer <> '' group by r.questionId")
    List<Object[]> countAnsweredByQuestionId();

    /** 复盘统计：该用户全部 record（经会话子查询关联），review 的 categoryAccuracy/sourceBreakdown/weakTags 数据源。 */
    @Query("select r from PracticeRecord r where r.sessionId in "
            + "(select s.id from PracticeSession s where s.userId = :userId) "
            + "order by r.answeredAt desc")
    List<PracticeRecord> findAllByUserId(@Param("userId") String userId);
}
