package com.aiinterview.v2.report.repository;

import com.aiinterview.v2.report.entity.Report;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface ReportRepository extends JpaRepository<Report, String> {

    List<Report> findByInterviewIdInAndStatus(Collection<String> interviewIds, String status);

    long countByStatus(String status);
}
