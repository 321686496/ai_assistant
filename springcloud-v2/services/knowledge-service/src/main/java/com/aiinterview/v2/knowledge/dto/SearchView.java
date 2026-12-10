package com.aiinterview.v2.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record SearchView(String query, String mode, List<Hit> hits) {

    public SearchView {
        if (hits == null) {
            hits = List.of();
        }
    }

    public record Hit(String documentId, String documentName, String heading, String content,
                      double score, String source) {

        public Hit {
            if (source == null || source.isBlank()) {
                source = "doc";
            }
        }

        /** 兼容旧调用方（报告链路等）的构造器，默认来源为用户文档。 */
        public Hit(String documentId, String documentName, String heading, String content, double score) {
            this(documentId, documentName, heading, content, score, "doc");
        }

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
