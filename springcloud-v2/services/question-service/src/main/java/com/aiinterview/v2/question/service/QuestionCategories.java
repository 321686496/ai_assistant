package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.error.BusinessException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class QuestionCategories {
    public record Node(String id, String parentId, String name) {}
    public record Create(@NotBlank @Size(max = 64) String name, @Size(max = 36) String parentId) {}
    public record Rename(@NotBlank @Size(max = 64) String name) {}

    private final JdbcTemplate jdbc;

    public QuestionCategories(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Node> list() {
        return jdbc.query("select id, parent_id, name from questions.question_categories order by lower(name), id",
                (rs, row) -> new Node(rs.getString("id"), rs.getString("parent_id"), rs.getString("name")));
    }

    public Node create(Create command) {
        String parentId = command.parentId() == null || command.parentId().isBlank() ? null : command.parentId();
        if (parentId != null) require(parentId);
        Node node = new Node(UUID.randomUUID().toString(), parentId, command.name().strip());
        try {
            jdbc.update("insert into questions.question_categories (id, parent_id, name) values (?, ?, ?)",
                    node.id(), node.parentId(), node.name());
            return node;
        } catch (DuplicateKeyException e) {
            throw duplicate();
        } catch (DataIntegrityViolationException e) {
            throw missing();
        }
    }

    @org.springframework.transaction.annotation.Transactional
    public Node rename(String id, Rename command) {
        Node existing = lock(id);
        String name = command.name().strip();
        try {
            int rows = jdbc.update("update questions.question_categories set name = ? where id = ?", name, id);
            if (rows == 0) throw missing();
            jdbc.update("update questions.questions set category = ?, version = version + 1 where category_id = ?", name, id);
            return new Node(id, existing.parentId(), name);
        } catch (DuplicateKeyException e) {
            throw duplicate();
        }
    }

    public void delete(String id) {
        try {
            int rows = jdbc.update("delete from questions.question_categories where id = ?", id);
            if (rows == 0) throw missing();
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(409, "CATEGORY_IN_USE", "请先移走此分类中的题目，并删除其子分类");
        }
    }

    public Node require(String id) {
        return jdbc.query("select id, parent_id, name from questions.question_categories where id = ?",
                (rs, row) -> new Node(rs.getString("id"), rs.getString("parent_id"), rs.getString("name")), id)
                .stream().findFirst().orElseThrow(QuestionCategories::missing);
    }

    public Node lock(String id) {
        return jdbc.query("select id, parent_id, name from questions.question_categories where id = ? for update",
                (rs, row) -> new Node(rs.getString("id"), rs.getString("parent_id"), rs.getString("name")), id)
                .stream().findFirst().orElseThrow(QuestionCategories::missing);
    }

    public List<String> subtree(String id) {
        List<Node> nodes = list();
        if (nodes.stream().noneMatch(node -> node.id().equals(id))) return List.of();
        var pending = new ArrayDeque<String>();
        var result = new ArrayList<String>();
        pending.add(id);
        while (!pending.isEmpty()) {
            String current = pending.removeFirst();
            result.add(current);
            nodes.stream().filter(node -> Objects.equals(node.parentId(), current))
                    .map(Node::id).forEach(pending::addLast);
        }
        return result;
    }

    public String path(String id) {
        var names = new ArrayDeque<String>();
        String current = id;
        while (current != null) {
            Node node = require(current);
            names.addFirst(node.name());
            current = node.parentId();
        }
        return String.join(" / ", names);
    }

    private static BusinessException duplicate() {
        return new BusinessException(409, "DUPLICATE_CATEGORY", "同一级分类下已有这个名称");
    }

    private static BusinessException missing() {
        return BusinessException.notFound("CATEGORY_NOT_FOUND", "分类不存在或已删除");
    }
}
