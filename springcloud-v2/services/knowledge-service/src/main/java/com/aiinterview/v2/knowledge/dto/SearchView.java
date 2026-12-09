package com.aiinterview.v2.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record SearchView(String query, String mode, List<Hit> hits) {

    public record Hit(String documentId, String documentName, String heading, String content, double score) {

        @JsonProperty("document_id")
        public String documentIdAlias() {
            return documentId;
        }

        @JsonProperty("document_name")
        public String documentNameAlias() {
            return documentName;
        }
    }
}
