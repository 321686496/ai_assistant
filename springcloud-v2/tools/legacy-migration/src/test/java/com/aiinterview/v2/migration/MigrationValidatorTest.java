package com.aiinterview.v2.migration;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MigrationValidatorTest {
    private final MigrationValidator validator = new MigrationValidator();

    @Test
    void acceptsValidRecord() {
        LegacyRecord record = new LegacyRecord("batch-1", "user", "u1", "{\"name\":\"Ada\"}");
        assertTrue(validator.validate(record).isEmpty());
    }

    @Test
    void rejectsMissingRequiredFields() {
        LegacyRecord record = new LegacyRecord(null, null, null, "{}");
        assertEquals(List.of("batchId is required", "resourceType is required", "recordId is required"), validator.validate(record));
    }

    @Test
    void rejectsDuplicateBatchId() {
        List<LegacyRecord> records = List.of(
                new LegacyRecord("same", "user", "u1", "{}"),
                new LegacyRecord("same", "interview", "i1", "{}"));
        MigrationResult result = new LegacyMapper(validator).map(records);
        assertEquals(1, result.invalidRecords().size());
        assertTrue(result.invalidRecords().getFirst().errors().contains("duplicate batchId"));
    }
}
