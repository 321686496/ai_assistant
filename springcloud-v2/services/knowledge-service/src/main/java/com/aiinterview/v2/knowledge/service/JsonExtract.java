package com.aiinterview.v2.knowledge.service;

/**
 * 从模型输出中提取第一个完整 JSON 对象/数组，兼容 Markdown 围栏与前后废话。
 */
public final class JsonExtract {

    private JsonExtract() {
    }

    public static String extract(String raw) {
        if (raw == null) {
            return null;
        }
        String text = stripFence(raw.trim());
        int start = firstJsonStart(text);
        if (start < 0) {
            return null;
        }
        boolean inString = false;
        boolean escaped = false;
        int objectDepth = 0;
        int arrayDepth = 0;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> inString = true;
                case '{' -> objectDepth++;
                case '}' -> objectDepth--;
                case '[' -> arrayDepth++;
                case ']' -> arrayDepth--;
                default -> {
                }
            }
            if (objectDepth == 0 && arrayDepth == 0 && i > start) {
                return text.substring(start, i + 1);
            }
            if (objectDepth < 0 || arrayDepth < 0) {
                return null;
            }
        }
        return null;
    }

    private static String stripFence(String text) {
        if (!text.startsWith("```")) {
            return text;
        }
        int firstLine = text.indexOf('\n');
        if (firstLine < 0) {
            return text;
        }
        int end = text.lastIndexOf("```");
        return end <= firstLine ? text.substring(firstLine + 1) : text.substring(firstLine + 1, end);
    }

    private static int firstJsonStart(String text) {
        int object = text.indexOf('{');
        int array = text.indexOf('[');
        if (object < 0) {
            return array;
        }
        if (array < 0) {
            return object;
        }
        return Math.min(object, array);
    }
}
