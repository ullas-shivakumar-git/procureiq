package com.ullas.procureiq.policy;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PolicyMarkdownTest {

    static final String CONTRACT = """
            # ErgoNest Furniture: supply contract

            ErgoNest supplies chairs.

            ## Delivery
            Standard lead time is 20 days.

            ## Late delivery penalty
            1.5% per week, capped at 7.5%.
            """;

    @Test
    void splitsOnHeadingsWithTitleTypeAndOverview() {
        PolicyMarkdown.Document doc = PolicyMarkdown.parse("contract-ergonest-furniture", CONTRACT);

        assertThat(doc.title()).isEqualTo("ErgoNest Furniture: supply contract");
        assertThat(doc.docType()).isEqualTo("contract");
        assertThat(doc.chunks()).extracting(PolicyMarkdown.Chunk::section)
                .containsExactly("Overview", "Delivery", "Late delivery penalty");
        assertThat(doc.chunks()).extracting(PolicyMarkdown.Chunk::index).containsExactly(0, 1, 2);
        assertThat(doc.chunks().get(2).content()).isEqualTo("1.5% per week, capped at 7.5%.");
    }

    @Test
    void embeddingTextCarriesTitleAndSection() {
        PolicyMarkdown.Document doc = PolicyMarkdown.parse("contract-ergonest-furniture", CONTRACT);
        assertThat(PolicyMarkdown.embeddingText(doc, doc.chunks().get(2)))
                .isEqualTo("ErgoNest Furniture: supply contract - Late delivery penalty\n1.5% per week, capped at 7.5%.");
    }

    @Test
    void longSectionsBecomeOverlappingWindows() {
        String longText = String.join(" ", Collections.nCopies(700, "word"));
        List<String> parts = PolicyMarkdown.split(longText);

        // 700 words, windows of 300 stepping by 260: [0,300) [260,560) [520,700)
        assertThat(parts).hasSize(3);
        assertThat(parts.get(0).split(" ")).hasSize(PolicyMarkdown.MAX_WORDS);
        assertThat(parts.get(2).split(" ")).hasSize(180);
    }

    @Test
    void overlapRepeatsTheWordsAroundEachCut() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 400; i++) {
            sb.append('w').append(i).append(' ');
        }
        List<String> parts = PolicyMarkdown.split(sb.toString().strip());
        assertThat(parts.get(0)).endsWith("w299");
        assertThat(parts.get(1)).startsWith("w260 ");
    }

    @Test
    void rejectsUnknownPrefixAndMissingTitle() {
        assertThatThrownBy(() -> PolicyMarkdown.parse("notes-x", CONTRACT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PolicyMarkdown.parse("policy-x", "## Only a section\ntext"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
