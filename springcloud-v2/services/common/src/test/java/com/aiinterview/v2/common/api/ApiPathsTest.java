package com.aiinterview.v2.common.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApiPathsTest {

    @Test
    void career与questions前缀符合设计规格() {
        assertThat(ApiPaths.CAREER).isEqualTo("/api/v2/career");
        assertThat(ApiPaths.QUESTIONS).isEqualTo("/api/v2/questions");
        assertThat(ApiPaths.CAREER).startsWith(ApiPaths.API_V2);
    }

    @Test
    void 既有前缀不受影响() {
        assertThat(ApiPaths.KNOWLEDGE).isEqualTo("/api/v2/knowledge");
        assertThat(ApiPaths.INTERVIEWS).isEqualTo("/api/v2/interviews");
    }
}
