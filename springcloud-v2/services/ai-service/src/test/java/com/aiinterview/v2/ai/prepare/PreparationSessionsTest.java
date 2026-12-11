package com.aiinterview.v2.ai.prepare;

import com.aiinterview.v2.common.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:preparation;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:preparation-test-schema.sql",
        "spring.flyway.enabled=false",
        "spring.cloud.nacos.discovery.enabled=false"
})
@AutoConfigureMockMvc
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class PreparationSessionsTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired PlatformTransactionManager transactionManager;
    @MockitoBean PreparationAgent agent;

    @BeforeEach void clearDatabase() {
        jdbc.update("delete from ai.preparation_messages");
        jdbc.update("delete from ai.preparation_sessions");
    }

    @AfterEach void clearUser() { UserContext.clear(); }

    @Test void createsListsAndRetrievesOnlyAuthenticatedUsersSessions() throws Exception {
        UserContext.set(new UserContext.CurrentUser("alice", "USER"));
        mvc.perform(post("/api/v2/ai/prepare/sessions").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").isNotEmpty());
        mvc.perform(get("/api/v2/ai/prepare/sessions"))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)));
        String id = jdbc.queryForObject("select id from ai.preparation_sessions where user_id='alice'", String.class);
        UserContext.set(new UserContext.CurrentUser("bob", "USER"));
        mvc.perform(get("/api/v2/ai/prepare/sessions/{id}/messages", id)).andExpect(status().isNotFound());
        UserContext.clear();
        mvc.perform(get("/api/v2/ai/prepare/sessions")).andExpect(status().isUnauthorized());
    }

    @Test void persistsUserAssistantAndArtifactsAndDeduplicatesRequestId() throws Exception {
        UserContext.set(new UserContext.CurrentUser("alice", "USER"));
        mvc.perform(post("/api/v2/ai/prepare/sessions").contentType(MediaType.APPLICATION_JSON).content("{}"));
        String id = jdbc.queryForObject("select id from ai.preparation_sessions where user_id='alice'", String.class);
        when(agent.reply(eq("alice"), anyList())).thenReturn(new PreparationAgent.Reply("Next step", mapper.readTree("{\"sources\":[],\"plan\":[\"p\"],\"tools\":[]}")));
        String requestId = UUID.randomUUID().toString();
        String body = mapper.writeValueAsString(new Request(requestId, "Help me prepare"));
        mvc.perform(post("/api/v2/ai/prepare/sessions/{id}/messages", id).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2))).andExpect(jsonPath("$[0].role").value("user"))
                .andExpect(jsonPath("$[1].content").value("Next step"));
        org.junit.jupiter.api.Assertions.assertEquals("p", mapper.readTree(jdbc.queryForObject(
                "select cast(artifacts as varchar) from ai.preparation_messages where session_id=? and role='assistant'", String.class, id))
                .path("plan").get(0).asText());
        mvc.perform(post("/api/v2/ai/prepare/sessions/{id}/messages", id).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)));
        verify(agent, times(1)).reply(eq("alice"), anyList());
    }

    @Test void failedAgentReplyIsNotStoredAndCanBeRetried() throws Exception {
        UserContext.set(new UserContext.CurrentUser("alice", "USER"));
        mvc.perform(post("/api/v2/ai/prepare/sessions").contentType(MediaType.APPLICATION_JSON).content("{}"));
        String id = jdbc.queryForObject("select id from ai.preparation_sessions where user_id='alice'", String.class);
        when(agent.reply(eq("alice"), anyList())).thenThrow(new IllegalStateException("model unavailable"))
                .thenReturn(new PreparationAgent.Reply("Recovered", mapper.readTree("{}")));
        String body = mapper.writeValueAsString(new Request(UUID.randomUUID().toString(), "Prepare"));
        mvc.perform(post("/api/v2/ai/prepare/sessions/{id}/messages", id).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isInternalServerError());
        org.junit.jupiter.api.Assertions.assertEquals(0, jdbc.queryForObject("select count(*) from ai.preparation_messages", Integer.class));
        mvc.perform(post("/api/v2/ai/prepare/sessions/{id}/messages", id).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)));
    }

    @Test void trimsOldCompleteTurnsToStayWithinAgentHistoryBudget() throws Exception {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            jdbc.update("insert into ai.preparation_sessions(id,user_id,title,updated_at) values(?,?,?,now())", "budget", "alice", "Budget");
            for (int i = 0; i < 12; i++) {
                jdbc.update("insert into ai.preparation_messages(id,session_id,request_id,role,content,artifacts,created_at) values(?,?,?,? ,?,?,now())",
                        UUID.randomUUID().toString(), "budget", UUID.randomUUID().toString(), "user", "old " + i + " ".repeat(1200), "{}");
                jdbc.update("insert into ai.preparation_messages(id,session_id,role,content,artifacts,created_at) values(?,?,?, ?,?,now())",
                        UUID.randomUUID().toString(), "budget", "assistant", "reply " + i, "{}");
            }
        });
        UserContext.set(new UserContext.CurrentUser("alice", "USER"));
        when(agent.reply(eq("alice"), anyList())).thenReturn(new PreparationAgent.Reply("Answer", mapper.readTree("{}")));
        mvc.perform(post("/api/v2/ai/prepare/sessions/{id}/messages", "budget").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new Request(UUID.randomUUID().toString(), "current question"))))
                .andExpect(status().isOk());
        org.mockito.ArgumentCaptor<List<dev.langchain4j.data.message.ChatMessage>> history = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(agent).reply(eq("alice"), history.capture());
        org.junit.jupiter.api.Assertions.assertTrue(history.getValue().size() < 26);
        org.junit.jupiter.api.Assertions.assertEquals(dev.langchain4j.data.message.UserMessage.class, history.getValue().get(history.getValue().size()-1).getClass());
    }

    private record Request(String requestId, String content) { }
}
