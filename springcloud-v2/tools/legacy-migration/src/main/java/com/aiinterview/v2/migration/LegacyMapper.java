package com.aiinterview.v2.migration;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class LegacyMapper {
    private final MigrationValidator validator;

    public LegacyMapper(MigrationValidator validator) { this.validator = validator; }

    public MigrationResult map(List<LegacyRecord> records) {
        int users = 0, interviews = 0, knowledgeDocuments = 0, reports = 0;
        List<MigrationResult.InvalidRecord> invalid = new ArrayList<>();
        List<MigrationResult.ImportResource> resources = new ArrayList<>();
        Set<String> batches = new HashSet<>();
        for (int i = 0; i < records.size(); i++) {
            LegacyRecord record = records.get(i);
            List<String> errors = new ArrayList<>(validator.validate(record));
            if (record.batchId() != null && !record.batchId().isBlank() && !batches.add(record.batchId())) errors.add("duplicate batchId");
            if (!errors.isEmpty()) {
                invalid.add(new MigrationResult.InvalidRecord(i, record.batchId(), List.copyOf(errors)));
                continue;
            }
            switch (record.resourceType()) {
                case "user" -> users++;
                case "interview" -> interviews++;
                case "knowledgeDocument" -> knowledgeDocuments++;
                case "report" -> reports++;
                default -> throw new IllegalStateException("validated resource type was not mapped");
            }
            resources.add(new MigrationResult.ImportResource(record.batchId(), record.resourceType(), record.recordId()));
        }
        return new MigrationResult(users, interviews, knowledgeDocuments, reports, List.copyOf(invalid), List.copyOf(resources));
    }
}
