package com.stellarloft.content.support.view;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryViewDailyBufferTest {

    private static final LocalDate DATE = LocalDate.of(2026, 1, 1);

    private final InMemoryViewDailyBuffer buffer = new InMemoryViewDailyBuffer();

    @Test
    void buffersRowsUntilAcknowledged() {
        buffer.recordPost(7L, "u:1", DATE);
        buffer.recordQuestion(9L, "g:abc", DATE);

        assertThat(buffer.peekPostRows()).containsExactly(new ViewDailyRow(DATE, 7L, "u:1"));
        assertThat(buffer.peekQuestionRows()).containsExactly(new ViewDailyRow(DATE, 9L, "g:abc"));
        assertThat(buffer.pendingPostRows()).isEqualTo(1);
        assertThat(buffer.pendingQuestionRows()).isEqualTo(1);

        buffer.ackPostRows(List.of(new ViewDailyRow(DATE, 7L, "u:1")));
        buffer.ackQuestionRows(List.of(new ViewDailyRow(DATE, 9L, "g:abc")));

        assertThat(buffer.peekPostRows()).isEmpty();
        assertThat(buffer.peekQuestionRows()).isEmpty();
    }

    @Test
    void peekIsIdempotentBeforeAck() {
        buffer.recordPost(7L, "u:1", DATE);

        assertThat(buffer.peekPostRows()).hasSize(1);
        assertThat(buffer.peekPostRows()).hasSize(1);
    }
}
