package com.stellarloft.content.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.map.PostTagMapper;
import com.stellarloft.content.map.TagMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TagServiceImplCacheTest {

    @Test
    void hotListUsesVersionedKeyAndCountChangeInvalidatesIt() {
        TagMapper tagMapper = mock(TagMapper.class);
        JsonCache cache = mock(JsonCache.class);
        when(cache.versionedKey(eq("tag:hot"), anyString())).thenReturn("tag-hot-key");
        when(cache.get(eq("tag-hot-key"), any(TypeReference.class))).thenReturn(Optional.empty());
        when(tagMapper.selectList(any())).thenReturn(List.of());
        TagServiceImpl service = new TagServiceImpl(
                tagMapper, mock(PostTagMapper.class), cache, cleanGuard());

        service.listHot(10, "java");
        service.adjustPostCount(1L, 1);

        verify(cache).put(eq("tag-hot-key"), any(), any(Duration.class));
        verify(cache).bumpVersionAfterCommit("tag:hot");
    }

    @Test
    void renameInvalidatesHotList() {
        TagMapper tagMapper = mock(TagMapper.class);
        JsonCache cache = mock(JsonCache.class);
        Tag tag = new Tag();
        tag.setId(1L);
        tag.setName("old");
        when(tagMapper.selectById(1L)).thenReturn(tag);
        when(tagMapper.selectOne(any())).thenReturn(null);
        TagServiceImpl service = new TagServiceImpl(
                tagMapper, mock(PostTagMapper.class), cache, cleanGuard());

        service.rename(1L, "new");

        verify(cache).bumpVersionAfterCommit("tag:hot");
    }

    private static SensitiveContentGuard cleanGuard() {
        return new SensitiveContentGuard(new SensitiveWordMatcher(null));
    }
}
