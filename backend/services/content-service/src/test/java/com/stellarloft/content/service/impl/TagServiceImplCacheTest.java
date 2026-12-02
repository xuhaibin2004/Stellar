package com.stellarloft.content.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.content.config.TagProperties;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.dto.TagCreateRequest;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.map.PostTagMapper;
import com.stellarloft.content.map.TagAliasMapper;
import com.stellarloft.content.map.TagFollowMapper;
import com.stellarloft.content.map.TagMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 热门标签缓存的失效口径：任何会改变热门结果的写操作（新建 / 改名 / 启停 / 别名 / 合并 / 删除 / 计数变化）
 * 都必须在提交后 bump {@code tag:hot}，否则停用后 10 分钟内仍会出现在热门列表里。
 */
class TagServiceImplCacheTest {

    @Test
    void hotListUsesVersionedKeyAndCountChangeInvalidatesIt() {
        TagMapper tagMapper = mock(TagMapper.class);
        JsonCache cache = mock(JsonCache.class);
        when(cache.versionedKey(eq("tag:hot"), anyString())).thenReturn("tag-hot-key");
        when(cache.get(eq("tag-hot-key"), any(TypeReference.class))).thenReturn(Optional.empty());
        when(tagMapper.selectActiveHot(any(), eq(10))).thenReturn(List.of());
        TagServiceImpl service = service(tagMapper, cache);

        service.listHot(10, "java");
        service.adjustPostCount(1L, 1);

        verify(cache).put(eq("tag-hot-key"), any(), any(Duration.class));
        verify(cache).bumpVersionAfterCommit("tag:hot");
    }

    @Test
    void hotListOnlyQueriesActiveTags() {
        TagMapper tagMapper = mock(TagMapper.class);
        JsonCache cache = mock(JsonCache.class);
        when(cache.versionedKey(eq("tag:hot"), anyString())).thenReturn("tag-hot-key");
        when(cache.get(eq("tag-hot-key"), any(TypeReference.class))).thenReturn(Optional.empty());
        when(tagMapper.selectActiveHot(any(), eq(5))).thenReturn(List.of());
        TagServiceImpl service = service(tagMapper, cache);

        service.listHot(5, "  ja  ");

        // 停用标签的排除写死在 SQL（is_active = 1），这里断言关键词被转成 %ja% 交给 Mapper
        verify(tagMapper).selectActiveHot("%ja%", 5);
    }

    @Test
    void renameInvalidatesHotList() {
        TagMapper tagMapper = mock(TagMapper.class);
        TagAliasMapper aliasMapper = mock(TagAliasMapper.class);
        JsonCache cache = mock(JsonCache.class);
        Tag tag = tag(1L, "old");
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag);
        when(tagMapper.selectById(1L)).thenReturn(tag);
        when(tagMapper.countByName("new", 1L)).thenReturn(0);
        when(aliasMapper.selectList(any())).thenReturn(List.of());
        TagServiceImpl service = service(tagMapper, aliasMapper, cache);

        service.rename(1L, "new");

        verify(cache).bumpVersionAfterCommit("tag:hot");
    }

    @Test
    void createAndAliasChangesInvalidateHotList() {
        TagMapper tagMapper = mock(TagMapper.class);
        TagAliasMapper aliasMapper = mock(TagAliasMapper.class);
        JsonCache cache = mock(JsonCache.class);
        when(tagMapper.countByName(anyString(), any())).thenReturn(0);
        when(aliasMapper.countByAlias(anyString(), any())).thenReturn(0);
        when(tagMapper.insert(any(Tag.class))).thenAnswer(invocation -> {
            Tag candidate = invocation.getArgument(0);
            candidate.setId(42L);
            return 1;
        });
        // update 内部用锁行读到的实体组装响应；停用后 setActive 需要重新读到停用状态
        when(tagMapper.selectByIdForUpdate(42L)).thenReturn(tag(42L, "Java"));
        when(tagMapper.selectById(42L)).thenReturn(tag(42L, "Java"));
        when(aliasMapper.selectList(any())).thenReturn(List.of());
        TagServiceImpl service = service(tagMapper, aliasMapper, cache);

        service.create(9L, new TagCreateRequest("Java", null, null));
        service.setActive(42L, false);
        service.addAlias(9L, 42L, "jdk");

        // 新建 / 停用 / 加别名各一次
        verify(cache, times(3)).bumpVersionAfterCommit("tag:hot");
    }

    private static TagServiceImpl service(TagMapper tagMapper, JsonCache cache) {
        return service(tagMapper, mock(TagAliasMapper.class), cache);
    }

    private static TagServiceImpl service(TagMapper tagMapper, TagAliasMapper aliasMapper, JsonCache cache) {
        return new TagServiceImpl(tagMapper, aliasMapper, mock(TagFollowMapper.class),
                mock(PostTagMapper.class), cache, cleanGuard(), new TagProperties());
    }

    private static Tag tag(Long id, String name) {
        Tag tag = new Tag();
        tag.setId(id);
        tag.setName(name);
        tag.setIsActive(1);
        return tag;
    }

    private static SensitiveContentGuard cleanGuard() {
        return new SensitiveContentGuard(new SensitiveWordMatcher(null));
    }
}
