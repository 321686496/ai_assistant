package com.aiinterview.v2.migration;

import java.util.List;

public record MigrationResult(int users, int interviews, int knowledgeDocuments, int reports,
                             List<InvalidRecord> invalidRecords, List<ImportResource> importResources) {
    public record InvalidRecord(int index, String batchId, List<String> errors) {}
    public record ImportResource(String batchId, String resourceType, String recordId) {}
}
