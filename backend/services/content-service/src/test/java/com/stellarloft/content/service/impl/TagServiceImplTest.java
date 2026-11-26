package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.map.PostTagMapper;
import com.stellarloft.content.map.TagMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TagServiceImplTest {

    private TagMapper tagMapper;
    private PostTagMapper postTagMapper;
    private JsonCache cache;
    private TagServiceImpl service;

    @BeforeEach
    void setUp() {
        tagMapper = mock(TagMapper.class);
        postTagMapper = mock(PostTagMapper.class);
        cache = mock(JsonCache.class);
        service = new TagServiceImpl(tagMapper, postTagMapper, cache,
                new SensitiveContentGuard(new SensitiveWordMatcher("forbidden")));
    }

    @Test
    void findOrCreateRejectsSensitiveNamesBeforeReadingOrCreatingTags() {
        assertThatThrownBy(() -> service.findOrCreateByNames(List.of("safe", "FORBIDDEN")))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        verifyNoInteractions(tagMapper, postTagMapper);
    }

    @Test
    void findOrCreateRefsUsesTheSameSensitiveWordGuard() {
        assertThatThrownBy(() -> service.findOrCreateRefs(List.of("prefix-forbidden")))
                .isInstanceOf(BizException.class);

        verifyNoInteractions(tagMapper, postTagMapper);
    }

    @Test
    void renameRejectsSensitiveNameBeforeDuplicateCheckOrUpdate() {
        Tag tag = tag(1L, "old");
        when(tagMapper.selectById(1L)).thenReturn(tag);

        assertThatThrownBy(() -> service.rename(1L, "forbidden"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("敏感词");

        assertThat(tag.getName()).isEqualTo("old");
        verify(tagMapper, never()).selectOne(any());
        verify(tagMapper, never()).updateById(any(Tag.class));
        verifyNoInteractions(cache);
    }

    @Test
    void findOrCreateNormalizesDeduplicatesAndCreatesOnlyMissingNames() {
        Tag existing = tag(1L, "Java");
        when(tagMapper.selectList(any())).thenReturn(List.of(existing));
        when(tagMapper.insert(any(Tag.class))).thenAnswer(invocation -> {
            Tag candidate = invocation.getArgument(0);
            candidate.setId(2L);
            return 1;
        });

        List<Tag> tags = service.findOrCreateByNames(List.of(" java ", "JAVA", "Spring"));

        assertThat(tags).extracting(Tag::getId).containsExactly(1L, 2L);
        assertThat(tags).extracting(Tag::getName).containsExactly("Java", "Spring");
        verify(tagMapper).insert(any(Tag.class));
        verify(cache).bumpVersionAfterCommit("tag:hot");
    }

    @Test
    void deleteIfEmptyLocksAndDeletesOnlyWhenNoLiveContentRelationExists() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "empty"));
        when(tagMapper.hasContentRelations(1L)).thenReturn(false);

        service.deleteIfEmpty(1L);

        verify(tagMapper).selectByIdForUpdate(1L);
        verify(tagMapper).hasContentRelations(1L);
        verify(tagMapper).deleteById(1L);
        verify(cache).bumpVersionAfterCommit("tag:hot");
    }

    @Test
    void deleteIfEmptyDoesNotDeleteWhenAnyLiveRelationExists() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "busy"));
        when(tagMapper.hasContentRelations(1L)).thenReturn(true);

        assertThatThrownBy(() -> service.deleteIfEmpty(1L))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(tagMapper, never()).deleteById(any(Tag.class));
        verifyNoInteractions(cache);
    }

    @Test
    void concurrentDeleteObservesMissingTagAfterWinnerCommits() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "empty")).thenReturn(null);

        service.deleteIfEmpty(1L);

        assertThatThrownBy(() -> service.deleteIfEmpty(1L))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        verify(tagMapper).deleteById(1L);
    }

    private static Tag tag(Long id, String name) {
        Tag tag = new Tag();
        tag.setId(id);
        tag.setName(name);
        return tag;
    }
}
