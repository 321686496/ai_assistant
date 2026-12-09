package com.aiinterview.v2.interview.repository;

import com.aiinterview.v2.interview.entity.Utterance;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface UtteranceRepository extends JpaRepository<Utterance, String> {

    List<Utterance> findByInterviewIdOrderByStartMsAsc(String interviewId);

    List<Utterance> findByInterviewIdOrderBySeqAsc(String interviewId);

    List<Utterance> findByInterviewIdAndSeqGreaterThanOrderBySeqAsc(String interviewId, int seq);

    long countByInterviewId(String interviewId);

    @Query("select u.interviewId, count(u) from Utterance u where u.interviewId in :ids group by u.interviewId")
    List<Object[]> countGrouped(@Param("ids") Collection<String> ids);

    void deleteByInterviewId(String interviewId);

    @Modifying
    @Query("update Utterance u set u.speaker = :speaker where u.interviewId = :interviewId and u.id in :ids")
    int updateSpeaker(@Param("interviewId") String interviewId, @Param("ids") Collection<String> ids,
                      @Param("speaker") String speaker);
}
