package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.repository.QuestionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionAdminServiceTest {

    private QuestionRepository questionRepository;
    private QuestionAdminService service;
    private QuestionCategories categories;

    @Test
    void 批量采纳只保存分类内不重名的草稿() {
        when(categories.lock("java")).thenReturn(new QuestionCategories.Node("java", "backend", "Java 开发"));
        when(questionRepository.existsByCategoryIdAndTitleIgnoreCase("java", "已有题目")).thenReturn(true);
        var existing = new QuestionCommand("已有题目", "题干", "CONCEPT", null, "HARD", List.of(), "参考答案", "PUBLISHED");
        var fresh = new QuestionCommand(" 新题目 ", "题干", "CONCEPT", null, "HARD", List.of(), "参考答案", "PUBLISHED");
        assertThat(service.importDrafts("operator", "java", List.of(existing, fresh)))
                .isEqualTo(new QuestionAdminService.BatchResult(1, 1));
        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionRepository).save(captor.capture());
        assertThat(captor.getValue().getTitle()).isEqualTo("新题目");
        assertThat(captor.getValue().getCategoryId()).isEqualTo("java");
        assertThat(captor.getValue().getStatus()).isEqualTo(QuestionStatus.DRAFT);
        assertThat(captor.getValue().getSource().name()).isEqualTo("AI_ADOPTED");
    }

    @BeforeEach
    void setUp() {
        questionRepository = mock(QuestionRepository.class);
        // JpaRepository.save 在 mock 中默认返回 null，回填入参以模拟持久化后的实体
        when(questionRepository.save(any(Question.class))).thenAnswer(invocation -> invocation.getArgument(0));
        categories = mock(QuestionCategories.class);
        service = new QuestionAdminService(questionRepository, categories);
    }

    @Test
    void 创建题目并按命令解析类型难度与状态() {
        QuestionCommand command = new QuestionCommand("什么是 B+ 树", "描述索引结构", "coding",
                "后端开发", "hard", List.of("MySQL", "索引"), "B+ 树要点", "published");

        service.create("admin-1", command);

        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionRepository).save(captor.capture());
        Question saved = captor.getValue();
        assertThat(saved.getType()).isEqualTo(QuestionType.CODING);
        assertThat(saved.getDifficulty()).isEqualTo(Difficulty.HARD);
        assertThat(saved.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);
        assertThat(saved.getPublishedAt()).isNotNull();
        assertThat(saved.getCategory()).isEqualTo("后端开发");
        assertThat(saved.tagList()).containsExactly("MySQL", "索引");
    }

    @Test
    void 非法状态值返回400() {
        QuestionCommand command = new QuestionCommand("t", null, null, null, null, null, null, "FROZEN");
        assertThatThrownBy(() -> service.create("admin-1", command))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("INVALID_STATUS"));
    }

    @Test
    void 发布不存在的题目返回404() {
        when(questionRepository.findById("q-x")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.publish("q-x"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("QUESTION_NOT_FOUND"));
    }

    @Test
    void 更新仅覆盖非空字段() {
        Question question = Question.create("q-1", "admin-1", "旧标题", "旧内容",
                QuestionType.CONCEPT, "通用", Difficulty.EASY, List.of("旧标签"), "旧答案", QuestionStatus.DRAFT);
        when(questionRepository.findById("q-1")).thenReturn(Optional.of(question));

        service.update("q-1", new QuestionCommand("新标题", null, "SYSTEM_DESIGN", null,
                "MEDIUM", List.of("新标签"), null, null));

        assertThat(question.getTitle()).isEqualTo("新标题");
        assertThat(question.getType()).isEqualTo(QuestionType.SYSTEM_DESIGN);
        assertThat(question.getDifficulty()).isEqualTo(Difficulty.MEDIUM);
        assertThat(question.tagList()).containsExactly("新标签");
        assertThat(question.getContent()).isEqualTo("旧内容");
        assertThat(question.getReferenceAnswer()).isEqualTo("旧答案");
        assertThat(question.getStatus()).isEqualTo(QuestionStatus.DRAFT);
    }

    @Test
    void 已下架题目可重新发布且保留首次publishedAt() throws Exception {
        Question question = Question.create("q-1", "admin-1", "t", "c",
                QuestionType.CONCEPT, "通用", Difficulty.MEDIUM, List.of(), "a", QuestionStatus.PUBLISHED);
        java.time.Instant firstPublishedAt = question.getPublishedAt();
        question.disable();
        assertThat(question.getStatus()).isEqualTo(QuestionStatus.DISABLED);
        Thread.sleep(2);
        when(questionRepository.findById("q-1")).thenReturn(Optional.of(question));

        service.publish("q-1");

        assertThat(question.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);
        assertThat(question.getPublishedAt()).isEqualTo(firstPublishedAt);
        verify(questionRepository).save(question);
    }

    @Test
    void 草稿直接发布并记录publishedAt() {
        Question question = Question.create("q-2", "admin-1", "t", "c",
                QuestionType.CONCEPT, "通用", Difficulty.MEDIUM, List.of(), "a", QuestionStatus.DRAFT);
        when(questionRepository.findById("q-2")).thenReturn(Optional.of(question));

        service.publish("q-2");

        assertThat(question.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);
        assertThat(question.getPublishedAt()).isNotNull();
    }

    @Test
    void 更新传空字符串清空可选文本字段_tags传空数组清空_空type难度保持原值() {
        Question question = Question.create("q-1", "admin-1", "旧标题", "旧内容",
                QuestionType.CONCEPT, "通用", Difficulty.EASY, List.of("旧标签"), "旧答案", QuestionStatus.DRAFT);
        when(questionRepository.findById("q-1")).thenReturn(Optional.of(question));

        service.update("q-1", new QuestionCommand("新标题", "", "", "", "", List.of(), "", null));

        assertThat(question.getTitle()).isEqualTo("新标题");
        assertThat(question.getContent()).isEmpty();
        assertThat(question.getCategory()).isEmpty();
        assertThat(question.getReferenceAnswer()).isEmpty();
        assertThat(question.tagList()).isEmpty();
        assertThat(question.getType()).isEqualTo(QuestionType.CONCEPT);
        assertThat(question.getDifficulty()).isEqualTo(Difficulty.EASY);
    }

    @Test
    void 更新空白标题被忽略且null字段保持原值() {
        Question question = Question.create("q-1", "admin-1", "旧标题", "旧内容",
                QuestionType.CONCEPT, "通用", Difficulty.EASY, List.of("旧标签"), "旧答案", QuestionStatus.DRAFT);
        when(questionRepository.findById("q-1")).thenReturn(Optional.of(question));

        service.update("q-1", new QuestionCommand("   ", null, null, null, null, null, null, null));

        assertThat(question.getTitle()).isEqualTo("旧标题");
        assertThat(question.getContent()).isEqualTo("旧内容");
        assertThat(question.getCategory()).isEqualTo("通用");
        assertThat(question.getReferenceAnswer()).isEqualTo("旧答案");
        assertThat(question.tagList()).containsExactly("旧标签");
    }

    @Test
    void view组装未授权时参考答案为空() {
        Question question = Question.create("q-1", "admin-1", "t", "c",
                QuestionType.CONCEPT, "通用", Difficulty.MEDIUM, List.of("tag"), "参考答案", QuestionStatus.PUBLISHED);
        QuestionView view = QuestionView.from(question, false);
        assertThat(view.referenceAnswer()).isNull();
        assertThat(QuestionView.from(question, true).referenceAnswer()).isEqualTo("参考答案");
        assertThat(view.type()).isEqualTo("CONCEPT");
        assertThat(view.tags()).containsExactly("tag");
    }
}
