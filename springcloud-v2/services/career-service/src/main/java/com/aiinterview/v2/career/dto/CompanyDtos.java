package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.Company;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/** 公司字典的请求/视图契约。 */
public final class CompanyDtos {

    private CompanyDtos() {
    }

    public record CompanyCommand(String name, String industry, String size, String website, String notes) {
    }

    public record CompanyView(String id, String name, String industry, String size, String website,
                              String notes, boolean global, Instant createdAt) {

        public static CompanyView of(Company company) {
            return new CompanyView(company.getId(), company.getName(), company.getIndustry(),
                    company.getSize(), company.getWebsite(), company.getNotes(),
                    company.isGlobal(), company.getCreatedAt());
        }
    }

    /** AI 解析 JSON 以对象形式内嵌在 analysis 字段返回（落库仍为字符串列）。 */
    public record PositionView(String id, String companyId, String title, String jdText,
                               JsonNode analysis, String sourceUrl, String status, Instant createdAt) {
    }
}
