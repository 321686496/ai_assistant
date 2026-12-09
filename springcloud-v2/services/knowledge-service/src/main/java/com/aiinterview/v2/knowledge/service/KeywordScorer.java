package com.aiinterview.v2.knowledge.service;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 无向量时的兜底检索：中英文混合切分为词元，按命中比例打分。
 */
public final class KeywordScorer {

    private KeywordScorer() {
    }

    public static double score(String query, String heading, String content) {
        Set<String> tokens = tokens(query);
        if (tokens.isEmpty()) {
            return 0;
        }
        String haystack = ((heading == null ? "" : heading) + "\n" + (content == null ? "" : content))
                .toLowerCase();
        int matched = 0;
        for (String token : tokens) {
            if (haystack.contains(token)) {
                matched++;
            }
        }
        double base = (double) matched / tokens.size();
        if (heading != null && !heading.isBlank()) {
            String lowerHeading = heading.toLowerCase();
            int headingHits = 0;
            for (String token : tokens) {
                if (lowerHeading.contains(token)) {
                    headingHits++;
                }
            }
            base += 0.2 * headingHits / tokens.size();
        }
        return Math.min(1.0, base);
    }

    static Set<String> tokens(String query) {
        Set<String> tokens = new LinkedHashSet<>();
        if (query == null) {
            return tokens;
        }
        String lower = query.toLowerCase().trim();
        StringBuilder ascii = new StringBuilder();
        StringBuilder cjk = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN) {
                flushAscii(ascii, tokens);
                cjk.append(c);
            } else if (Character.isLetterOrDigit(c)) {
                flushCjk(cjk, tokens);
                ascii.append(c);
            } else {
                flushAscii(ascii, tokens);
                flushCjk(cjk, tokens);
            }
        }
        flushAscii(ascii, tokens);
        flushCjk(cjk, tokens);
        return tokens;
    }

    private static void flushAscii(StringBuilder buffer, Set<String> tokens) {
        if (buffer.length() >= 2) {
            tokens.add(buffer.toString());
        }
        buffer.setLength(0);
    }

    private static void flushCjk(StringBuilder buffer, Set<String> tokens) {
        String text = buffer.toString();
        if (text.length() == 1) {
            tokens.add(text);
        } else {
            for (int i = 0; i + 1 < text.length(); i++) {
                tokens.add(text.substring(i, i + 2));
            }
        }
        buffer.setLength(0);
    }
}
