package com.ullas.procureiq.policy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Parses one policy or contract file and splits it into chunks for embedding.
 *
 * <p>File format: the first "# " line is the title; the paragraph before the first "## " heading is
 * the "Overview" section; every "## " heading starts a section. The slug (file name without .md)
 * starts with "policy-" or "contract-", which sets the document type.
 *
 * <p>Chunking: one chunk per section, because a section is the unit people cite ("Late delivery
 * penalty"). A section longer than {@link #MAX_WORDS} words, about 400 tokens, is split again into
 * windows that overlap by {@link #OVERLAP_WORDS} words (about 50 tokens), so a sentence that straddles
 * a cut is whole in at least one window. Words are counted rather than tokens: it needs no tokenizer,
 * and English prose averages about 1.3 tokens per word.
 */
public final class PolicyMarkdown {

    static final int MAX_WORDS = 300;
    static final int OVERLAP_WORDS = 40;
    static final String OVERVIEW = "Overview";

    public record Chunk(String section, int index, String content) {
    }

    public record Document(String slug, String title, String docType, List<Chunk> chunks) {
    }

    private PolicyMarkdown() {
    }

    public static Document parse(String slug, String markdown) {
        String docType;
        if (slug.startsWith("policy-")) {
            docType = "policy";
        } else if (slug.startsWith("contract-")) {
            docType = "contract";
        } else {
            throw new IllegalArgumentException("Policy file name must start with policy- or contract-: " + slug);
        }

        String title = null;
        String section = OVERVIEW;
        StringBuilder body = new StringBuilder();
        List<Chunk> chunks = new ArrayList<>();
        for (String line : markdown.replace("\r\n", "\n").split("\n")) {
            if (title == null && line.startsWith("# ")) {
                title = line.substring(2).strip();
            } else if (line.startsWith("## ")) {
                addSection(chunks, section, body.toString());
                section = line.substring(3).strip();
                body.setLength(0);
            } else {
                body.append(line).append('\n');
            }
        }
        addSection(chunks, section, body.toString());
        if (title == null) {
            throw new IllegalArgumentException("Policy file has no '# ' title line: " + slug);
        }
        return new Document(slug, title, docType, List.copyOf(chunks));
    }

    private static void addSection(List<Chunk> chunks, String section, String body) {
        String text = body.strip();
        if (text.isEmpty()) {
            return;
        }
        for (String part : split(text)) {
            chunks.add(new Chunk(section, chunks.size(), part));
        }
    }

    /** Short sections stay whole; long ones become overlapping windows of MAX_WORDS words. */
    static List<String> split(String text) {
        String[] words = text.split("\\s+");
        if (words.length <= MAX_WORDS) {
            return List.of(text);
        }
        List<String> parts = new ArrayList<>();
        int step = MAX_WORDS - OVERLAP_WORDS;
        for (int start = 0; start < words.length; start += step) {
            int end = Math.min(start + MAX_WORDS, words.length);
            parts.add(String.join(" ", Arrays.copyOfRange(words, start, end)));
            if (end == words.length) {
                break;
            }
        }
        return parts;
    }

    /**
     * What gets embedded: title and section in front of the text, so a chunk that only says
     * "1.5% per week, capped at 7.5%" still carries which supplier and which clause it is.
     */
    public static String embeddingText(Document doc, Chunk chunk) {
        return doc.title() + " - " + chunk.section() + "\n" + chunk.content();
    }
}
