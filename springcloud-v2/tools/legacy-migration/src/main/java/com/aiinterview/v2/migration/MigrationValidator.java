package com.aiinterview.v2.migration;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class MigrationValidator {
    private static final Set<String> TYPES = Set.of("user", "interview", "knowledgeDocument", "report");

    public List<String> validate(LegacyRecord record) {
        List<String> errors = new ArrayList<>();
        if (record.batchId() == null || record.batchId().isBlank()) errors.add("batchId is required");
        if (record.resourceType() == null || record.resourceType().isBlank()) errors.add("resourceType is required");
        else if (!TYPES.contains(record.resourceType())) errors.add("unsupported resourceType: " + record.resourceType());
        if (record.recordId() == null || record.recordId().isBlank()) errors.add("recordId is required");
        if (record.payload() == null || record.payload().isBlank()) errors.add("payload is required");
        return errors;
    }
}
