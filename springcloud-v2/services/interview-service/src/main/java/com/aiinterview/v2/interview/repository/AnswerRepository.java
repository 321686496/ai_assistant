package com.aiinterview.v2.interview.repository;

import com.aiinterview.v2.interview.entity.Answer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AnswerRepository extends JpaRepository<Answer, String> {

    List<Answer> findByInterviewIdOrderByCreatedAtAsc(String interviewId);

    void deleteByInterviewId(String interviewId);
}
