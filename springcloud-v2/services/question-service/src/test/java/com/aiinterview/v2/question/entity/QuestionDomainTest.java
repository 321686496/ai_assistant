package com.aiinterview.v2.question.entity;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class QuestionDomainTest {

    @Test
    void 手动创建题目默认草稿状态与宽容解析() {
        Question question = Question.create("q-1", "admin-1", "什么是 HashMap", "描述底层结构",
                QuestionType.parseOrDefault("CODING", QuestionType.CONCEPT), "后端开发",
                Difficulty.parseOrDefault("HARD", Difficulty.MEDIUM),
                List.of("Java", "集合"), "数组+链表+红黑树", QuestionStatus.PUBLISHED);

        assertThat(question.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);
        assertThat(question.getPublishedAt()).isNotNull();
        assertThat(question.getSource()).isEqualTo(QuestionSource.MANUAL);
        assertThat(question.tagList()).containsExactly("Java", "集合");
        assertThat(QuestionType.parseOrDefault("WRONG", QuestionType.CONCEPT)).isEqualTo(QuestionType.CONCEPT);
        assertThat(Difficulty.parseOrDefault(null, Difficulty.MEDIUM)).isEqualTo(Difficulty.MEDIUM);
    }

    @Test
    void 发布与下架幂等且记录发布时间() {
        Question question = Question.create("q-1", "admin-1", "t", "", QuestionType.CONCEPT,
                "", Difficulty.MEDIUM, List.of(), "", QuestionStatus.DRAFT);
        question.publish();
        var first = question.getPublishedAt();
        question.publish();
        assertThat(question.getPublishedAt()).isEqualTo(first);
        question.disable();
        assertThat(question.getStatus()).isEqualTo(QuestionStatus.DISABLED);
        question.disable();
        assertThat(question.getStatus()).isEqualTo(QuestionStatus.DISABLED);
    }

    @Test
    void ai采纳工厂直接发布并标记来源() {
        Question adopted = Question.adopt("q-2", "u-1", "AI 生成的题", "内容",
                QuestionType.CODING, List.of("Redis"), "要点");

        assertThat(adopted.getSource()).isEqualTo(QuestionSource.AI_ADOPTED);
        assertThat(adopted.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);
        assertThat(adopted.getCreatedBy()).isEqualTo("u-1");
        assertThat(adopted.getDifficulty()).isEqualTo(Difficulty.MEDIUM);
        assertThat(adopted.getCategory()).isEmpty();
    }

    @Test
    void 会话创建与结束状态机() {
        PracticeSession session = PracticeSession.create("s-1", "u-1", PracticeSource.AI_GENERATED,
                "{\"requestId\":\"r1\"}", List.of());
        assertThat(session.getStatus()).isEqualTo(PracticeSessionStatus.ONGOING);
        assertThat(session.getFinishedAt()).isNull();
        assertThat(session.questionIdList()).isEmpty();

        session.finish();
        assertThat(session.getStatus()).isEqualTo(PracticeSessionStatus.FINISHED);
        assertThat(session.getFinishedAt()).isNotNull();
        session.finish();
        assertThat(session.getFinishedAt()).isNotNull();
    }

    @Test
    void 作答记录只允许作答一次且采纳回写幂等标记() {
        PracticeRecord record = PracticeRecord.forGeneratedQuestion("r-1", "s-1",
                "{\"title\":\"AI 题\",\"type\":\"CODING\",\"tags\":[\"Redis\"]}");

        assertThat(record.isAnswered()).isFalse();
        assertThat(record.getQuestionId()).isNull();
        record.answer("我的作答");
        assertThat(record.isAnswered()).isTrue();
        assertThat(record.getAnsweredAt()).isNotNull();

        record.applySelfRating(SelfRating.parse("FUZZY"));
        assertThat(record.getSelfRating()).isEqualTo(SelfRating.FUZZY);
        assertThat(SelfRating.parse("WRONG")).isNull();

        record.markAdopted("q-9");
        assertThat(record.isAdopted()).isTrue();

        PracticeRecord bankRecord = PracticeRecord.forBankQuestion("r-2", "s-1", "q-1");
        assertThat(bankRecord.isAdopted()).isFalse();
    }
}
