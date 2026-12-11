package com.aiinterview.v2.ai.prepare;

import com.aiinterview.v2.common.security.UserContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v2/ai/prepare/sessions")
public class PreparationController {
    private final PreparationSessions sessions;

    public PreparationController(PreparationSessions sessions) {
        this.sessions = sessions;
    }

    public record SendRequest(@NotNull String requestId, @NotBlank @Size(max = 12000) String content) { }

    @GetMapping
    public List<PreparationSessions.Session> list() {
        return sessions.list(UserContext.requireUserId());
    }

    @PostMapping
    public PreparationSessions.Session create() {
        return sessions.create(UserContext.requireUserId());
    }

    @GetMapping("/{id}/messages")
    public List<PreparationSessions.Message> messages(@PathVariable String id) {
        return sessions.messages(UserContext.requireUserId(), id);
    }

    @PostMapping("/{id}/messages")
    public List<PreparationSessions.Message> send(@PathVariable String id, @Valid @RequestBody SendRequest request) {
        return sessions.send(UserContext.requireUserId(), id, request.requestId(), request.content());
    }
}
