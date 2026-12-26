package com.jiakao.ydt.examai.service;

import java.util.Locale;

/**
 * Stateful streaming filter that strips {@code <think>...</think>} blocks across
 * arbitrary chunk boundaries (including single-character splits and unclosed tags).
 */
public final class StreamingThinkTagFilter {

    private static final String OPEN_TAG = "<think>";
    private static final String CLOSE_TAG = "</think>";

    private boolean inThink = false;
    private final StringBuilder pending = new StringBuilder();

    public synchronized String accept(String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(chunk.length());
        for (int i = 0; i < chunk.length(); i++) {
            char c = chunk.charAt(i);
            if (!inThink) {
                if (pending.isEmpty()) {
                    if (c == '<') {
                        pending.append(c);
                    } else {
                        out.append(c);
                    }
                } else {
                    pending.append(c);
                    String candidate = pending.toString().toLowerCase(Locale.ROOT);
                    if (OPEN_TAG.equals(candidate)) {
                        pending.setLength(0);
                        inThink = true;
                    } else if (!OPEN_TAG.startsWith(candidate)) {
                        if (c == '<') {
                            out.append(pending, 0, pending.length() - 1);
                            pending.setLength(0);
                            pending.append('<');
                        } else {
                            out.append(pending);
                            pending.setLength(0);
                        }
                    }
                }
            } else {
                if (pending.isEmpty()) {
                    if (c == '<') {
                        pending.append(c);
                    }
                } else {
                    pending.append(c);
                    String candidate = pending.toString().toLowerCase(Locale.ROOT);
                    if (CLOSE_TAG.equals(candidate)) {
                        pending.setLength(0);
                        inThink = false;
                    } else if (!CLOSE_TAG.startsWith(candidate)) {
                        pending.setLength(0);
                        if (c == '<') {
                            pending.append('<');
                        }
                    }
                }
            }
        }
        return out.toString();
    }

    public synchronized String flush() {
        if (inThink) {
            pending.setLength(0);
            return "";
        }
        String remaining = pending.toString();
        pending.setLength(0);
        return remaining;
    }

    public static String stripAll(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StreamingThinkTagFilter filter = new StreamingThinkTagFilter();
        return filter.accept(raw) + filter.flush();
    }
}
