package com.aiinterview.v2.ai.service;

import com.aiinterview.v2.ai.config.AiProperties;
import com.aiinterview.v2.ai.repository.AiConfigGroupRepository;
import com.aiinterview.v2.ai.repository.AiSettingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiConfigGroupServiceTest {

    private final AiConfigGroupRepository repository = mock(AiConfigGroupRepository.class);
    private final AiProperties defaults = new AiProperties("https://example.com/v1", "configured-key",
            "default-chat", "default-answer", "default-judge", "default-asr", "default-embedding", null);
    private final AiConfigGroupService service = new AiConfigGroupService(repository,
            mock(AiSettingRepository.class), defaults, "test-token");

    @Test
    void usesDefaultsWithoutApiKeyWhenNoGroupIsEnabled() {
        when(repository.findByEnabledTrue()).thenReturn(Optional.empty());
        when(repository.count()).thenReturn(1L);

        assertEquals(new AiConfigGroupService.Snapshot("openai-compatible", defaults.baseUrl(), "",
                defaults.chatModel(), defaults.answerModel(), defaults.judgeModel(),
                defaults.asrModel(), defaults.embeddingModel()), service.snapshot());
    }

    @ParameterizedTest
    @CsvSource({"x, ****", "abcd, ****", "abcde, ***bcde", "'', ''"})
    void masksApiKeysInGroupViews(String apiKey, String expectedMask) {
        AiConfigGroupService.AiGroupView group = service.create(new AiConfigGroupService.AiGroupCommand(
                "Test group", defaults.baseUrl(), apiKey, null, null, null, null, null, null, null));

        assertEquals(expectedMask, group.apiKeyMasked());
    }
}
