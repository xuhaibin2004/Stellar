package com.stellarloft.content.domain.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SearchSnippetTest {

    @Test
    void respectsEightThousandCodePointBoundaryAfterPlainTextNormalization() {
        assertThat(SearchSnippet.toPlainText("a".repeat(7999))).hasSize(7999);
        assertThat(SearchSnippet.of("a".repeat(7999), List.of()).text())
                .isEqualTo("a".repeat(150) + "…");

        assertThat(SearchSnippet.toPlainText("a".repeat(8000))).hasSize(8000);
        assertThat(SearchSnippet.of("a".repeat(8000), List.of()).text())
                .isEqualTo("a".repeat(150) + "…");

        assertThat(SearchSnippet.toPlainText("a".repeat(8001))).hasSize(8001);
        assertThat(SearchSnippet.of("a".repeat(8001), List.of()).text())
                .isEqualTo("a".repeat(150) + "…");
    }

    @Test
    void centersWindowAroundMatchThatOnlyOccursAfterEightThousandCharacters() {
        String markdown = "x".repeat(8000) + " Needle tail";

        SearchSnippet.Snippet snippet = SearchSnippet.of(markdown, List.of("needle"));

        assertThat(snippet.text()).startsWith("…").contains("Needle tail");
        assertThat(snippet.text()).doesNotContain("x".repeat(151));
        assertThat(snippet.highlights()).containsExactly(new SearchSnippet.Range(140, 146));
        assertThat(snippet.text().substring(snippet.highlights().get(0).start(),
                snippet.highlights().get(0).end())).isEqualTo("Needle");
    }

    @Test
    void highlightsMultipleTermsCaseInsensitivelyAndMergesAdjacentRanges() {
        SearchSnippet.Snippet snippet = SearchSnippet.of("Alpha beta ALPHABET gamma",
                List.of("alpha", "beta", "ALPHABET"));

        assertThat(snippet.highlights()).containsExactly(
                new SearchSnippet.Range(0, 5),
                new SearchSnippet.Range(6, 10),
                new SearchSnippet.Range(11, 19));
    }

    @Test
    void mergesOverlappingTermsAndOverlappingOccurrencesOfOneTerm() {
        assertThat(SearchSnippet.highlightRanges("ababa", List.of("aba", "bab")))
                .containsExactly(new SearchSnippet.Range(0, 5));
        assertThat(SearchSnippet.highlightRanges("aaaa", List.of("aa")))
                .containsExactly(new SearchSnippet.Range(0, 4));
    }

    @Test
    void usesUtf16RangesWithoutSplittingSupplementaryUnicodeCharacters() {
        SearchSnippet.Snippet snippet = SearchSnippet.of("😀CAFÉ café", List.of("café"));

        assertThat(snippet.highlights()).containsExactly(
                new SearchSnippet.Range(2, 6),
                new SearchSnippet.Range(7, 11));
        assertThat(snippet.text().substring(2, 6)).isEqualTo("CAFÉ");
        assertThat(SearchSnippet.highlightRanges("😀", List.of("\uD83D"))).isEmpty();
    }

    @Test
    void truncatesUnicodeByCodePointsAndKeepsSurrogatePairsIntact() {
        String text = "😀".repeat(8001);

        String snippet = SearchSnippet.of(text, List.of()).text();

        assertThat(snippet).isEqualTo("😀".repeat(150) + "…");
        assertThat(snippet.codePointCount(0, 300)).isEqualTo(150);
        assertThat(Character.isLowSurrogate(snippet.charAt(299))).isTrue();
    }

    @Test
    void stripsMarkdownButPreservesCodeTextAndUnderscores() {
        String plain = SearchSnippet.toPlainText("""
                # Title
                > **Quote** `my_var`
                ![alt](https://example.test/a.png) [link](https://example.test)
                ```java
                @Test void run() {}
                ```
                """);

        assertThat(plain).isEqualTo("Title Quote my_var alt link @Test void run() {}");
    }
}
