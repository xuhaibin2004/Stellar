package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.content.config.TagProperties;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.dto.TagCreateRequest;
import com.stellarloft.content.dto.TagUpdateRequest;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.entity.TagAlias;
import com.stellarloft.content.map.PostTagMapper;
import com.stellarloft.content.map.TagAliasMapper;
import com.stellarloft.content.map.TagFollowMapper;
import com.stellarloft.content.map.TagMapper;
import com.stellarloft.content.vo.AdminTagResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 标签服务的 Mockito 单测：敏感词门、别名归一、停用校验、I1 双表校验与缓存失效。
 *
 * <p>真正落库的语义（唯一键、别名迁移、计数重算）在 {@link TagGovernanceServiceTest} 里用 H2 验证。
 */
class TagServiceImplTest {

    private TagMapper tagMapper;
    private TagAliasMapper tagAliasMapper;
    private PostTagMapper postTagMapper;
    private TagFollowMapper tagFollowMapper;
    private JsonCache cache;
    private TagProperties properties;
    private TagServiceImpl service;

    @BeforeEach
    void setUp() {
        tagMapper = mock(TagMapper.class);
        tagAliasMapper = mock(TagAliasMapper.class);
        postTagMapper = mock(PostTagMapper.class);
        tagFollowMapper = mock(TagFollowMapper.class);
        cache = mock(JsonCache.class);
        properties = new TagProperties();
        service = service(properties);
    }

    private TagServiceImpl service(TagProperties tagProperties) {
        return new TagServiceImpl(tagMapper, tagAliasMapper, tagFollowMapper, postTagMapper, cache,
                new SensitiveContentGuard(new SensitiveWordMatcher("forbidden")), tagProperties);
    }

    // ===== 敏感词门 =====

    @Test
    void findOrCreateRejectsSensitiveNamesBeforeReadingOrCreatingTags() {
        assertThatThrownBy(() -> service.findOrCreateByNames(List.of("safe", "FORBIDDEN")))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        verifyNoInteractions(tagMapper, tagAliasMapper, postTagMapper);
    }

    @Test
    void findOrCreateRefsUsesTheSameSensitiveWordGuard() {
        assertThatThrownBy(() -> service.findOrCreateRefs(List.of("prefix-forbidden")))
                .isInstanceOf(BizException.class);

        verifyNoInteractions(tagMapper, tagAliasMapper, postTagMapper);
    }

    @Test
    void createRejectsSensitiveAliasBeforeAnyWrite() {
        assertThatThrownBy(() -> service.create(9L, new TagCreateRequest("Java", null, List.of("forbidden"))))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("敏感词");

        verify(tagMapper, never()).insert(any(Tag.class));
        verifyNoInteractions(cache);
    }

    @Test
    void updateRejectsSensitiveNameBeforeDuplicateCheckOrWrite() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "old", true));

        assertThatThrownBy(() -> service.update(1L, new TagUpdateRequest("forbidden", null, false)))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("敏感词");

        verify(tagMapper, never()).countByName(anyString(), any());
        verify(tagMapper, never()).updateById(any(Tag.class));
        verifyNoInteractions(cache);
    }

    // ===== 解析：归一 / 去重 / 别名 / 停用 / 自动创建开关 =====

    @Test
    void findOrCreateNormalizesDeduplicatesAndCreatesOnlyMissingNames() {
        Tag existing = tag(1L, "Java", true);
        when(tagMapper.selectByNames(any())).thenReturn(List.of(existing));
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
    void aliasResolvesToCanonicalTagWithoutCreatingNewRow() {
        when(tagAliasMapper.selectByAliases(any())).thenReturn(List.of(alias("js", 7L)));
        when(tagMapper.selectByIds(any())).thenReturn(List.of(tag(7L, "JavaScript", true)));

        List<Tag> tags = service.findOrCreateByNames(List.of("js"));

        assertThat(tags).extracting(Tag::getId).containsExactly(7L);
        assertThat(tags).extracting(Tag::getName).containsExactly("JavaScript");
        verify(tagMapper, never()).insert(any(Tag.class));
        // 别名命中的名字不会再按名称查一次
        verify(tagMapper, never()).selectByNames(any());
    }

    @Test
    void aliasAndCanonicalNameTogetherCollapseToSingleTag() {
        when(tagAliasMapper.selectByAliases(any())).thenReturn(List.of(alias("js", 7L)));
        when(tagMapper.selectByIds(any())).thenReturn(List.of(tag(7L, "JavaScript", true)));
        when(tagMapper.selectByNames(any())).thenReturn(List.of(tag(7L, "JavaScript", true)));

        List<Tag> tags = service.findOrCreateByNames(List.of("js", "JavaScript"));

        // 按 tagId 去重：否则会插两条关联并重复计数
        assertThat(tags).hasSize(1);
        assertThat(tags.get(0).getId()).isEqualTo(7L);
    }

    @Test
    void deactivatedTagIsRejectedForNewContent() {
        when(tagMapper.selectByNames(any())).thenReturn(List.of(tag(1L, "legacy", false)));

        assertThatThrownBy(() -> service.findOrCreateByNames(List.of("legacy")))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已停用")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
    }

    @Test
    void deactivatedTagCanBeRetainedWhenEditingTheSameContent() {
        when(tagMapper.selectByNames(any())).thenReturn(List.of(tag(1L, "legacy", false)));

        List<Tag> tags = service.findOrCreateByNames(List.of("legacy"), Set.of(1L));

        assertThat(tags).extracting(Tag::getId).containsExactly(1L);
    }

    @Test
    void autoCreateDisabledRejectsUnknownName() {
        TagProperties disabled = new TagProperties();
        disabled.setAutoCreate(false);
        TagServiceImpl strict = service(disabled);
        when(tagMapper.selectByNames(any())).thenReturn(List.of());

        assertThatThrownBy(() -> strict.findOrCreateByNames(List.of("brand-new")))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("不存在")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(tagMapper, never()).insert(any(Tag.class));
    }

    // ===== I1：新建 / 改名 / 别名 =====

    @Test
    void createRejectsNameThatCollidesWithExistingAlias() {
        when(tagMapper.countByName("js", null)).thenReturn(0);
        when(tagAliasMapper.countByAlias("js", null)).thenReturn(1);

        assertThatThrownBy(() -> service.create(9L, new TagCreateRequest("js", null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));
        verify(tagMapper, never()).insert(any(Tag.class));
    }

    @Test
    void createWritesTagAndAliases() {
        when(tagMapper.countByName(anyString(), any())).thenReturn(0);
        when(tagAliasMapper.countByAlias(anyString(), any())).thenReturn(0);
        when(tagMapper.insert(any(Tag.class))).thenAnswer(invocation -> {
            Tag candidate = invocation.getArgument(0);
            candidate.setId(42L);
            return 1;
        });
        when(tagMapper.selectById(42L)).thenReturn(tag(42L, "JavaScript", true));
        when(tagAliasMapper.selectList(any())).thenReturn(List.of(alias("js", 42L)));

        AdminTagResponse created = service.create(9L, new TagCreateRequest("JavaScript", "前端语言", List.of("js")));

        assertThat(created.id()).isEqualTo(42L);
        assertThat(created.aliases()).extracting(item -> item.alias()).containsExactly("js");
        verify(tagAliasMapper).insert(any(TagAlias.class));
        verify(cache).bumpVersionAfterCommit("tag:hot");
    }

    @Test
    void createRejectsAliasEqualToItsOwnName() {
        assertThatThrownBy(() -> service.create(9L, new TagCreateRequest("Java", null, List.of("java"))))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));
        verifyNoInteractions(tagMapper, cache);
    }

    @Test
    void renameToOwnAliasDeletesThatAliasFirst() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "old", true));
        when(tagMapper.countByName("js", 1L)).thenReturn(0);
        when(tagAliasMapper.selectList(any())).thenReturn(List.of(aliasWithId(99L, "js", 1L)));

        service.update(1L, new TagUpdateRequest("js", null, false));

        verify(tagAliasMapper).deleteById(99L);
        ArgumentCaptor<Tag> saved = ArgumentCaptor.forClass(Tag.class);
        verify(tagMapper).updateById(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo("js");
    }

    @Test
    void renameRejectsNameTakenByAnotherAlias() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "old", true));
        when(tagMapper.countByName("js", 1L)).thenReturn(0);
        when(tagAliasMapper.selectList(any())).thenReturn(List.of());
        when(tagAliasMapper.countByAlias("js", null)).thenReturn(1);

        assertThatThrownBy(() -> service.update(1L, new TagUpdateRequest("js", null, false)))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));
        verify(tagMapper, never()).updateById(any(Tag.class));
    }

    @Test
    void renameCanKeepOldNameAsAlias() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "old", true));
        when(tagMapper.countByName("new", 1L)).thenReturn(0);
        when(tagAliasMapper.selectList(any())).thenReturn(List.of());

        service.update(1L, new TagUpdateRequest("new", null, true));

        ArgumentCaptor<TagAlias> saved = ArgumentCaptor.forClass(TagAlias.class);
        verify(tagAliasMapper).insert(saved.capture());
        assertThat(saved.getValue().getAlias()).isEqualTo("old");
        assertThat(saved.getValue().getSource()).isEqualTo(TagAlias.SOURCE_MANUAL);
        assertThat(saved.getValue().getTagId()).isEqualTo(1L);
    }

    @Test
    void renameCaseOnlyDoesNotKeepOldNameAsAlias() {
        // java -> Java：只改大小写，在 utf8mb4_0900_ai_ci 下旧名与新名是同一个词。
        // 此时把旧名加成别名会造出「名称 == 别名」的行，破坏 I1（create 路径明确拒绝这种输入）。
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "java", true));
        when(tagAliasMapper.selectList(any())).thenReturn(List.of());

        service.update(1L, new TagUpdateRequest("Java", null, true));

        verify(tagAliasMapper, never()).insert(any(TagAlias.class));
        ArgumentCaptor<Tag> saved = ArgumentCaptor.forClass(Tag.class);
        verify(tagMapper).updateById(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo("Java");
        // 大小写不敏感地同名 → 不触发 I1 校验（否则会把自己的名字当成冲突）
        verify(tagMapper, never()).countByName(anyString(), any());
    }

    @Test
    void renameWithoutKeepingOldNameWritesNoAlias() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "old", true));
        when(tagMapper.countByName("new", 1L)).thenReturn(0);
        when(tagAliasMapper.selectList(any())).thenReturn(List.of());

        service.update(1L, new TagUpdateRequest("new", null, false));

        verify(tagAliasMapper, never()).insert(any(TagAlias.class));
    }

    @Test
    void addAliasRejectsValueEqualToTheTagOwnName() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "Java", true));

        assertThatThrownBy(() -> service.addAlias(9L, 1L, "java"))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));
        verify(tagAliasMapper, never()).insert(any(TagAlias.class));
    }

    @Test
    void addAliasRejectsNameTakenByAnotherTag() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "Java", true));
        when(tagMapper.countByName("spring", null)).thenReturn(1);

        assertThatThrownBy(() -> service.addAlias(9L, 1L, "spring"))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));
    }

    @Test
    void removeAliasRejectsAliasBelongingToAnotherTag() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "Java", true));
        when(tagAliasMapper.selectById(99L)).thenReturn(aliasWithId(99L, "js", 2L));

        assertThatThrownBy(() -> service.removeAlias(1L, 99L))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        verify(tagAliasMapper, never()).deleteById(anyLong());
    }

    // ===== 启停 =====

    @Test
    void deactivateIsIdempotentAndInvalidatesHotListOnce() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "Java", true));
        when(tagMapper.selectById(1L)).thenReturn(tag(1L, "Java", false));

        AdminTagResponse response = service.setActive(1L, false);

        assertThat(response.active()).isFalse();
        verify(tagMapper).updateById(any(Tag.class));
        verify(cache).bumpVersionAfterCommit("tag:hot");
    }

    @Test
    void deactivatingAnAlreadyInactiveTagDoesNotWrite() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "Java", false));
        when(tagMapper.selectById(1L)).thenReturn(tag(1L, "Java", false));

        service.setActive(1L, false);

        verify(tagMapper, never()).updateById(any(Tag.class));
        verifyNoInteractions(cache);
    }

    // ===== 删除 / 合并 =====

    @Test
    void deleteIfEmptyLocksAndDeletesAliasesThenTheTag() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "empty", true));
        when(tagMapper.hasContentRelations(1L)).thenReturn(false);

        service.deleteIfEmpty(1L);

        verify(tagMapper).selectByIdForUpdate(1L);
        verify(tagMapper).hasContentRelations(1L);
        verify(tagAliasMapper).deleteByTagId(1L);
        verify(tagMapper).deleteById(1L);
        verify(cache).bumpVersionAfterCommit("tag:hot");
    }

    @Test
    void deleteIfEmptyDoesNotDeleteWhenAnyLiveRelationExists() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "busy", true));
        when(tagMapper.hasContentRelations(1L)).thenReturn(true);

        assertThatThrownBy(() -> service.deleteIfEmpty(1L))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(tagMapper, never()).deleteById(any(Tag.class));
        verify(tagAliasMapper, never()).deleteByTagId(any());
        verifyNoInteractions(cache);
    }

    @Test
    void concurrentDeleteObservesMissingTagAfterWinnerCommits() {
        when(tagMapper.selectByIdForUpdate(1L)).thenReturn(tag(1L, "empty", true)).thenReturn(null);

        service.deleteIfEmpty(1L);

        assertThatThrownBy(() -> service.deleteIfEmpty(1L))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        verify(tagMapper).deleteById(1L);
    }

    @Test
    void mergeRejectsDeactivatedTargetBeforeTouchingRelations() {
        when(tagMapper.selectByIdForUpdate(2L)).thenReturn(tag(2L, "source", true));
        when(tagMapper.selectById(1L)).thenReturn(tag(1L, "target", false));

        assertThatThrownBy(() -> service.merge(2L, 1L))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("停用")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verifyNoInteractions(postTagMapper);
        verify(tagAliasMapper, never()).moveToTag(any(), any());
    }

    @Test
    void mergeMovesAliasesThenTurnsSourceNameIntoAliasAfterDeletingSource() {
        when(tagMapper.selectByIdForUpdate(2L)).thenReturn(tag(2L, "JS", true));
        when(tagMapper.selectById(1L)).thenReturn(tag(1L, "JavaScript", true));
        when(tagMapper.selectById(2L)).thenReturn(tag(2L, "JS", true));

        service.merge(2L, 1L);

        // I2：源标签原有别名整体改指向目标
        verify(tagAliasMapper).moveToTag(2L, 1L);
        // I5：源标签名成为目标别名，且必须在源标签行被删除之后插入
        InOrder order = inOrder(tagMapper, tagAliasMapper);
        order.verify(tagMapper).deleteById(2L);
        order.verify(tagAliasMapper).insert(org.mockito.ArgumentMatchers.<TagAlias>argThat(
                entity -> "JS".equals(entity.getAlias()) && entity.getTagId().equals(1L)
                        && TagAlias.SOURCE_MERGE.equals(entity.getSource())
                        && entity.getMergedFromTagId().equals(2L)));
        verify(tagMapper).recountAllCounts(1L);
        verify(cache).bumpVersionAfterCommit("tag:hot");
    }

    private static Tag tag(Long id, String name, boolean active) {
        Tag tag = new Tag();
        tag.setId(id);
        tag.setName(name);
        tag.setIsActive(active ? 1 : 0);
        return tag;
    }

    private static TagAlias alias(String value, Long tagId) {
        return aliasWithId(100L, value, tagId);
    }

    private static TagAlias aliasWithId(Long id, String value, Long tagId) {
        TagAlias alias = new TagAlias();
        alias.setId(id);
        alias.setAlias(value);
        alias.setTagId(tagId);
        alias.setSource(TagAlias.SOURCE_MANUAL);
        return alias;
    }
}
