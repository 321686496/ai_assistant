package com.aiinterview.v2.ai.service;

import com.aiinterview.v2.ai.config.AiProperties;
import com.aiinterview.v2.ai.entity.AiConfigGroup;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelConfig;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelRole;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.mockito.ArgumentCaptor;
import com.aiinterview.v2.ai.repository.AiConfigGroupRepository;
import com.aiinterview.v2.ai.repository.AiSettingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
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

        assertEquals(new ModelConfig(defaults.baseUrl(), "", defaults.chatModel()), service.modelConfig(ModelRole.chat));
        assertEquals(new ModelConfig(defaults.baseUrl(), "", defaults.asrModel()), service.modelConfig(ModelRole.asr));
    }

    @Test
    void storesIndependentPlatformAndOnlyReturnsMaskedKey() throws Exception {
        var mapper = new ObjectMapper();
        var command = mapper.readValue("""
                {"name":"Mixed","baseUrl":"https://shared.example/v1","apiKey":"shared-key",
                 "platforms":{"asr":{"baseUrl":"https://speech.example/v1","apiKey":"speech-key"},
                              "chat":{"baseUrl":"https://chat.example/v1","apiKey":"chat-key"}}}
                """, AiConfigGroupService.AiGroupCommand.class);
        var created = service.create(command);
        var response = mapper.valueToTree(created);
        assertEquals("https://speech.example/v1", response.at("/platforms/asr/baseUrl").asText());
        assertEquals("***-key", response.at("/platforms/asr/apiKeyMasked").asText());
        assertEquals(true, response.at("/platforms/asr/apiKey").isMissingNode());

        var saved = ArgumentCaptor.forClass(AiConfigGroup.class);
        verify(repository).save(saved.capture());
        when(repository.findByEnabledTrue()).thenReturn(Optional.of(saved.getValue()));
        when(repository.findById(created.id())).thenReturn(Optional.of(saved.getValue()));
        assertEquals(new ModelConfig("https://shared.example/v1", "shared-key", defaults.chatModel()),
                service.sharedChatConfig());
        assertEquals(new ModelConfig("https://chat.example/v1", "chat-key", defaults.chatModel()),
                service.modelConfig(ModelRole.chat));
        assertEquals(new ModelConfig("https://speech.example/v1", "speech-key", defaults.asrModel()),
                service.modelConfig(ModelRole.asr));

        service.update(created.id(), mapper.readValue("""
                {"name":"Mixed","baseUrl":"https://shared.example/v1",
                 "platforms":{"asr":{"baseUrl":"https://speech.example/v1"}}}
                """, AiConfigGroupService.AiGroupCommand.class));
        assertEquals("speech-key", service.modelConfig(ModelRole.asr).apiKey());

        service.update(created.id(), mapper.readValue("""
                {"name":"Shared","baseUrl":"https://shared.example/v1","platforms":{}}
                """, AiConfigGroupService.AiGroupCommand.class));
        assertEquals(new ModelConfig("https://shared.example/v1", "shared-key", defaults.asrModel()),
                service.modelConfig(ModelRole.asr));
    }

    @ParameterizedTest
    @CsvSource({"x, ****", "abcd, ****", "abcde, ***bcde", "'', ''"})
    void masksApiKeysInGroupViews(String apiKey, String expectedMask) {
        AiConfigGroupService.AiGroupView group = service.create(new AiConfigGroupService.AiGroupCommand(
                "Test group", defaults.baseUrl(), apiKey, null, null, null, null, null, null, null, null));

        assertEquals(expectedMask, group.apiKeyMasked());
    }
}
