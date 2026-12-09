package com.aiinterview.v2.knowledge.service;

import org.springframework.stereotype.Component;

/**
 * 按 Markdown 标题维护层级、按段落聚合并做定长重叠切片。
 */
@Component
public class TextChunker {

    public record Chunk(String heading, String content) {
    }

    public java.util.List<Chunk> chunk(String text, int size, int overlap) {
        java.util.List<Chunk> result = new java.util.ArrayList<>();
        if (text == null || text.isBlank()) {
            return result;
        }
        int chunkSize = Math.max(120, size);
        int overlapSize = Math.max(0, Math.min(overlap, chunkSize / 2));
        StringBuilder buffer = new StringBuilder();
        java.util.List<String> headings = new java.util.ArrayList<>();

        for (String rawLine : text.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String line = rawLine.strip();
            if (line.isEmpty()) {
                flush(buffer, headings, result, chunkSize, overlapSize);
                continue;
            }
            int level = headingLevel(line);
            if (level > 0) {
                flush(buffer, headings, result, chunkSize, overlapSize);
                while (headings.size() >= level) {
                    headings.remove(headings.size() - 1);
                }
                headings.add(line.substring(level).strip());
                continue;
            }
            buffer.append(line).append('\n');
            if (buffer.length() >= chunkSize * 2) {
                flush(buffer, headings, result, chunkSize, overlapSize);
            }
        }
        flush(buffer, headings, result, chunkSize, overlapSize);
        return result;
    }

    private void flush(StringBuilder buffer, java.util.List<String> headings,
                       java.util.List<Chunk> result, int size, int overlap) {
        String text = buffer.toString().replaceAll("\\s+", " ").strip();
        buffer.setLength(0);
        if (text.isEmpty()) {
            return;
        }
        String heading = String.join(" > ", headings);
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + size);
            if (end < text.length()) {
                end = betterBoundary(text, start, end);
            }
            String piece = text.substring(start, end).strip();
            if (!piece.isEmpty()) {
                result.add(new Chunk(heading, piece));
            }
            if (end >= text.length()) {
                break;
            }
            start = Math.max(end - overlap, start + 1);
        }
    }

    private int betterBoundary(String text, int start, int end) {
        int floor = start + Math.max(1, (end - start) / 2);
        for (int i = end; i > floor; i--) {
            char c = text.charAt(i - 1);
            if (c == '。' || c == '！' || c == '？' || c == '；' || c == '!' || c == '?' || c == ';') {
                return i;
            }
        }
        return end;
    }

    private int headingLevel(String line) {
        int level = 0;
        while (level < line.length() && level < 6 && line.charAt(level) == '#') {
            level++;
        }
        if (level > 0 && level < line.length() && Character.isWhitespace(line.charAt(level))) {
            return level;
        }
        return 0;
    }
}
