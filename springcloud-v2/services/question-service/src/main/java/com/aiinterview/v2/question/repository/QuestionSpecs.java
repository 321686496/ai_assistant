package com.aiinterview.v2.question.repository;

import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;

/** 管理侧题目列表筛选：status/type/category/keyword（title 模糊），全部可选。 */
public final class QuestionSpecs {

    private QuestionSpecs() {
    }

    public static Specification<Question> withFilters(QuestionStatus status, QuestionType type,
                                                      String category, String keyword) {
        return withFilters(status, type, category, keyword, null, null, null);
    }

    public static Specification<Question> withFilters(QuestionStatus status, QuestionType type,
                                                      String category, String keyword, List<String> categoryIds,
                                                      com.aiinterview.v2.question.entity.Difficulty difficulty,
                                                      com.aiinterview.v2.question.entity.QuestionSource source) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            if (category != null && !category.isBlank()) {
                predicates.add(cb.equal(root.get("category"), category.trim()));
            }
            if (categoryIds != null) {
                predicates.add(categoryIds.isEmpty() ? cb.disjunction() : root.get("categoryId").in(categoryIds));
            }
            if (difficulty != null) predicates.add(cb.equal(root.get("difficulty"), difficulty));
            if (source != null) predicates.add(cb.equal(root.get("source"), source));
            if (keyword != null && !keyword.isBlank()) {
                String pattern = "%" + keyword.strip().toLowerCase(java.util.Locale.ROOT)
                        .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
                predicates.add(cb.or(cb.like(cb.lower(root.get("title")), pattern, '!'),
                        cb.like(cb.lower(root.get("content")), pattern, '!'),
                        cb.like(cb.lower(root.get("tags")), pattern, '!')));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
