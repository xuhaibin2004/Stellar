package com.stellarloft.identity.converter;

import com.stellarloft.identity.api.ExportStatus;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.entity.AccountExport;
import com.stellarloft.identity.entity.ReputationLog;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserOAuthAccount;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class IdentityConverterSmokeTest {

    @Test
    void userBriefAndProfileExposeOnlyPublicFields() {
        User user = new User();
        user.setId(1L);
        user.setUsername("alice");
        user.setNickname("Alice");
        user.setRole("USER");
        user.setReputation(200);

        assertThat(UserConverter.toBrief(user).username()).isEqualTo("alice");
        var profile = UserConverter.toProfile(user, List.of("Java"), true, false);
        assertThat(profile.level()).isEqualTo(3);
        assertThat(profile.levelName()).isEqualTo("正式成员");
        assertThat(profile.techTags()).containsExactly("Java");
    }

    @Test
    void accountExportStatusOnlyDownloadableWhenCompletedWithFile() {
        AccountExport row = new AccountExport();
        row.setId(9L);
        row.setStatus(ExportStatus.COMPLETED);
        row.setFilePath("/tmp/export.zip");
        row.setCreatedAt(LocalDateTime.now());

        var vo = AccountExportConverter.toStatus(row);

        assertThat(vo.exportId()).isEqualTo(9L);
        assertThat(vo.downloadable()).isTrue();
    }

    @Test
    void reputationLogUsesActionLabel() {
        ReputationLog row = new ReputationLog();
        row.setId(3L);
        row.setAction(ReputationAction.POST_LIKED.name());
        row.setDelta(2);

        var item = ReputationLogConverter.toItem(row);

        assertThat(item.label()).isEqualTo("帖子被点赞");
        assertThat(item.delta()).isEqualTo(2);
    }

    @Test
    void userOAuthAccountConverterExposesBindingFieldsOnly() {
        UserOAuthAccount row = new UserOAuthAccount();
        row.setId(11L);
        row.setUserId(1L);
        row.setProvider("GITHUB");
        row.setProviderUserId("999");
        row.setProviderUsername("octocat");
        row.setProviderAvatarUrl("https://avatars.githubusercontent.com/u/999");
        row.setCreatedAt(LocalDateTime.now());

        var item = UserOAuthAccountConverter.toBindingItem(row);

        assertThat(item.provider()).isEqualTo("GITHUB");
        assertThat(item.providerUsername()).isEqualTo("octocat");
        assertThat(item.providerAvatarUrl()).isEqualTo("https://avatars.githubusercontent.com/u/999");
    }
}
