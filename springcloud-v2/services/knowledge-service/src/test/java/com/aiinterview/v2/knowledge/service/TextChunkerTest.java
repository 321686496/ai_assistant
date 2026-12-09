package com.aiinterview.v2.knowledge.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextChunkerTest {

    private final TextChunker chunker = new TextChunker();

    @Test
    void keepsMarkdownHeadingPath() {
        String text = "# 简历\n\n## 技能\nJava 后端开发，熟悉 Spring。熟悉 PostgreSQL。\n\n## 项目\n负责订单系统。";
        List<TextChunker.Chunk> chunks = chunker.chunk(text, 120, 20);

        assertEquals(2, chunks.size());
        assertEquals("简历 > 技能", chunks.get(0).heading());
        assertEquals("Java 后端开发，熟悉 Spring。熟悉 PostgreSQL。", chunks.get(0).content());
        assertEquals("简历 > 项目", chunks.get(1).heading());
        assertEquals("负责订单系统。", chunks.get(1).content());
    }

    @Test
    void splitsLongParagraphWithOverlap() {
        String sentence = "这是一段用于验证长文本切片的测试内容。";
        String text = "# 章节\n\n" + sentence.repeat(20);
        List<TextChunker.Chunk> chunks = chunker.chunk(text, 120, 40);

        assertTrue(chunks.size() > 1);
        for (TextChunker.Chunk chunk : chunks) {
            assertFalse(chunk.content().isBlank());
            assertEquals("章节", chunk.heading());
        }
    }

    @Test
    void blankTextProducesNothing() {
        assertTrue(chunker.chunk("   \n\t ", 500, 80).isEmpty());
        assertTrue(chunker.chunk(null, 500, 80).isEmpty());
    }
}
