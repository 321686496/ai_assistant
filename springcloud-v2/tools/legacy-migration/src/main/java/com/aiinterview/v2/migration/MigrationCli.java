package com.aiinterview.v2.migration;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.List;

public class MigrationCli {
    public static void main(String[] args) throws Exception {
        boolean importMode = false;
        String input = null;
        for (String arg : args) {
            if (arg.equals("--import")) importMode = true;
            else if (arg.equals("--dry-run")) importMode = false;
            else if (arg.startsWith("--input=")) input = arg.substring("--input=".length());
            else if (arg.equals("--input")) throw new IllegalArgumentException("use --input=<json-file>");
            else throw new IllegalArgumentException("unknown argument: " + arg);
        }
        if (input == null || input.isBlank()) throw new IllegalArgumentException("required: --input=<json-file>");
        ObjectMapper objectMapper = new ObjectMapper();
        List<LegacyRecord> records = objectMapper.readValue(Path.of(input).toFile(), new TypeReference<>() {});
        MigrationResult result = new LegacyMapper(new MigrationValidator()).map(records);
        System.out.println("mode=" + (importMode ? "import-manifest" : "dry-run"));
        System.out.printf("users=%d interviews=%d knowledgeDocuments=%d reports=%d invalidRecords=%d%n",
                result.users(), result.interviews(), result.knowledgeDocuments(), result.reports(), result.invalidRecords().size());
        if (!result.invalidRecords().isEmpty()) System.out.println(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(result.invalidRecords()));
        if (importMode) {
            System.out.println("Resources queued for service API import (no database writes performed):");
            System.out.println(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(result.importResources()));
        }
    }
}
