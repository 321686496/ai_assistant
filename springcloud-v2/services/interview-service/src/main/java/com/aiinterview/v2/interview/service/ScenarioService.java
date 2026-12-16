package com.aiinterview.v2.interview.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.interview.dto.ScenarioAdminView;
import com.aiinterview.v2.interview.dto.ScenarioCommand;
import com.aiinterview.v2.interview.dto.ScenarioView;
import com.aiinterview.v2.interview.entity.Scenario;
import com.aiinterview.v2.interview.repository.ScenarioRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 模拟面试场景：对外只下发题干，后台可见评分要点。
 */
@Service
public class ScenarioService {

    private static final TypeReference<List<Map<String, Object>>> QUESTION_TYPE = new TypeReference<>() {
    };

    private final ScenarioRepository scenarios;
    private final ObjectMapper objectMapper;

    public ScenarioService(ScenarioRepository scenarios, ObjectMapper objectMapper) {
        this.scenarios = scenarios;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<ScenarioView> publicList() {
        return scenarios.findByActiveTrueOrderBySortAscCreatedAtAsc().stream()
                .map(scenario -> new ScenarioView(scenario.getId(), scenario.getTitle(), scenario.getDescription(),
                        scenario.getCategory(), scenario.getDifficulty(), scenario.getDurationMin(),
                        questionsOf(scenario).size(), questionsOf(scenario).stream()
                        .map(item -> String.valueOf(item.getOrDefault("q", ""))).toList()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ScenarioAdminView> adminList() {
        return scenarios.findAllByOrderBySortAscCreatedAtAsc().stream().map(this::toAdminView).toList();
    }

    @Transactional(readOnly = true)
    public ScenarioAdminView adminGet(String id) {
        return toAdminView(require(id));
    }

    /**
     * 面试服务内部使用：返回上架场景的完整题目（含评分要点），供 WS 出题。
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> activeQuestions(String id) {
        Scenario scenario = scenarios.findByIdAndActiveTrue(id)
                .orElseThrow(() -> BusinessException.notFound("SCENARIO_NOT_FOUND", "模拟面试场景不存在或已下架"));
        return questionsOf(scenario);
    }

    /**
     * ws 出题时取上架场景标题用于来源文案；场景不存在返回空串（不阻塞出题）。
     */
    @Transactional(readOnly = true)
    public String activeScenarioTitle(String id) {
        return scenarios.findByIdAndActiveTrue(id).map(Scenario::getTitle).orElse("");
    }

    @Transactional
    public ScenarioAdminView create(ScenarioCommand command) {
        String id = UUID.randomUUID().toString().replace("-", "");
        Scenario scenario = new Scenario(id, command.title(), command.description(),
                command.category(), command.difficulty(),
                command.durationMin() == null ? 20 : command.durationMin(),
                writeQuestions(command.questions()),
                command.active() == null || command.active(),
                command.sort() == null ? 0 : command.sort());
        return toAdminView(scenarios.save(scenario));
    }

    @Transactional
    public ScenarioAdminView update(String id, ScenarioCommand command) {
        Scenario scenario = require(id);
        scenario.update(command.title(), command.description(), command.category(), command.difficulty(),
                command.durationMin() == null ? 0 : command.durationMin(),
                command.questions() == null ? null : writeQuestions(command.questions()),
                command.active(), command.sort());
        return toAdminView(scenario);
    }

    @Transactional
    public void delete(String id) {
        scenarios.delete(require(id));
    }

    private Scenario require(String id) {
        return scenarios.findById(id)
                .orElseThrow(() -> BusinessException.notFound("SCENARIO_NOT_FOUND", "场景不存在"));
    }

    private ScenarioAdminView toAdminView(Scenario scenario) {
        return new ScenarioAdminView(scenario.getId(), scenario.getTitle(), scenario.getDescription(),
                scenario.getCategory(), scenario.getDifficulty(), scenario.getDurationMin(),
                questionsOf(scenario), scenario.isActive(), scenario.getSort(), scenario.getCreatedAt());
    }

    private List<Map<String, Object>> questionsOf(Scenario scenario) {
        try {
            return objectMapper.readValue(scenario.getQuestions(), QUESTION_TYPE);
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private String writeQuestions(List<Map<String, Object>> questions) {
        try {
            return objectMapper.writeValueAsString(questions == null ? List.of() : questions);
        } catch (Exception e) {
            throw BusinessException.badRequest("INVALID_QUESTIONS", "题目格式不合法");
        }
    }
}
