package com.stellarloft.content.controller;

import com.stellarloft.identity.api.AccountExportBundle;
import com.stellarloft.identity.api.AccountExportPartitionProvider;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InternalAccountExportControllerTest {

    @Test
    void returnsPartitionsSortedByOrder() {
        AccountExportPartitionProvider posts = mock(AccountExportPartitionProvider.class);
        when(posts.partition()).thenReturn("posts");
        when(posts.order()).thenReturn(20);
        when(posts.export(7L)).thenReturn(List.of(Map.of("id", 1)));
        AccountExportPartitionProvider votes = mock(AccountExportPartitionProvider.class);
        when(votes.partition()).thenReturn("votes");
        when(votes.order()).thenReturn(60);
        when(votes.export(7L)).thenReturn(List.of());

        InternalAccountExportController controller =
                new InternalAccountExportController(List.of(votes, posts));
        AccountExportBundle bundle = controller.export(7L).data();

        assertThat(bundle.partitions()).extracting(p -> p.partition())
                .containsExactly("posts", "votes");
    }
}
