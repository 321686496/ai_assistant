package com.aiinterview.v2.question.repository;

import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface QuestionRepository extends JpaRepository<Question, String>, JpaSpecificationExecutor<Question> {

    /** 推荐候选池（题库量级冷启动阶段可控，全量拉取后内存打分；量大后再引入分页）。 */
    List<Question> findByStatus(QuestionStatus status);

    List<Question> findByIdIn(Collection<String> ids);

    long countByStatus(QuestionStatus status);

    boolean existsByCategoryIdAndTitleIgnoreCase(String categoryId, String title);

    @Query("select q.type, count(q) from Question q group by q.type")
    List<Object[]> countByType();

    @Query("select q.category, count(q) from Question q group by q.category")
    List<Object[]> countByCategory();
}
