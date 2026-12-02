package com.stellarloft.common.storage;

import com.stellarloft.common.api.BizException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalFileStorageTest {

    @TempDir
    Path tempDir;

    @Test
    void saveAndDeleteAreScopedToStorageRoot() throws Exception {
        LocalFileStorage storage = storage(tempDir.toString());
        String path = storage.save("avatars", "a.txt",
                new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)), 5);

        assertThat(path).isEqualTo("/uploads/avatars/a.txt");
        assertThat(Files.readString(tempDir.resolve("avatars/a.txt"))).isEqualTo("hello");

        storage.delete(path);
        assertThat(Files.exists(tempDir.resolve("avatars/a.txt"))).isFalse();
        storage.delete(path);
    }

    @Test
    void deleteRejectsPathTraversal() throws Exception {
        Path outside = tempDir.getParent().resolve("outside-storage-test.txt");
        Files.writeString(outside, "keep");
        LocalFileStorage storage = storage(tempDir.toString());

        storage.delete("/uploads/../outside-storage-test.txt");

        assertThat(Files.exists(outside)).isTrue();
        Files.deleteIfExists(outside);
    }

    @Test
    void saveRejectsFilenameTraversalAcrossCategory() {
        LocalFileStorage storage = storage(tempDir.toString());

        assertThatThrownBy(() -> storage.save("avatars", "../posts/a.txt",
                new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)), 5))
                .isInstanceOf(BizException.class);
        assertThat(Files.exists(tempDir.resolve("posts/a.txt"))).isFalse();
    }

    @Test
    void saveRejectsCategoryTraversalAndAbsoluteFilename() {
        LocalFileStorage storage = storage(tempDir.toString());

        assertThatThrownBy(() -> storage.save("../outside", "a.txt",
                new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)), 5))
                .isInstanceOf(BizException.class);

        Path absolute = tempDir.resolve("absolute.txt");
        assertThatThrownBy(() -> storage.save("avatars", absolute.toString(),
                new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)), 5))
                .isInstanceOf(BizException.class);
        assertThat(Files.exists(absolute)).isFalse();
    }

    @Test
    void saveAllowsNestedCategoryAndReturnsCanonicalPath() {
        LocalFileStorage storage = storage(tempDir.toString());

        String path = storage.save("posts/2026/11", "a.png",
                new ByteArrayInputStream("image".getBytes(StandardCharsets.UTF_8)), 5);

        assertThat(path).isEqualTo("/uploads/posts/2026/11/a.png");
        assertThat(Files.exists(tempDir.resolve("posts/2026/11/a.png"))).isTrue();
    }

    @Test
    void deleteRejectsTraversalIntoAnotherCategory() throws Exception {
        Path target = tempDir.resolve("posts/a.txt");
        Files.createDirectories(target.getParent());
        Files.writeString(target, "keep");
        LocalFileStorage storage = storage(tempDir.toString());

        storage.delete("/uploads/avatars/../posts/a.txt");

        assertThat(Files.exists(target)).isTrue();
    }

    @Test
    void deleteIgnoresExternalUrlAndMissingFile() {
        LocalFileStorage storage = storage(tempDir.toString());

        storage.delete("https://avatars.githubusercontent.com/u/1.png");
        storage.delete("/uploads/avatars/missing.png");
    }

    // ===== 多实例防呆门禁（P0-3c）=====

    @Test
    void relativeUploadDirFailsFastInCloudProfile() {
        assertThatThrownBy(() -> new LocalFileStorage("./uploads", false, env("cloud")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("绝对路径");
    }

    @Test
    void relativeUploadDirFailsFastInEveryProductionLikeProfile() {
        for (String profile : new String[]{"prod", "production", "staging"}) {
            assertThatThrownBy(() -> new LocalFileStorage("./uploads", false, env(profile)))
                    .as("profile=%s 必须 fail-fast", profile)
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void mixedProfileSetStillFailsFastBecauseProductionWins() {
        // 与 SecurityProfiles 同口径：dev + cloud 同时激活时按生产处理
        assertThatThrownBy(() -> new LocalFileStorage("./uploads", false, env("dev", "cloud")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void explicitOptOutAllowsRelativePathInCloudProfile() {
        // 相对路径落在 target/ 下，避免污染仓库
        assertThatCode(() -> new LocalFileStorage("target/test-uploads-opt-out", true, env("cloud")))
                .doesNotThrowAnyException();
    }

    @Test
    void devAndTestProfilesKeepRelativePathWorking() throws Exception {
        for (String profile : new String[]{"dev", "test"}) {
            LocalFileStorage storage =
                    new LocalFileStorage("target/test-uploads-relative", false, env(profile));
            String path = storage.save("avatars", "a.txt",
                    new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)), 5);
            assertThat(path).isEqualTo("/uploads/avatars/a.txt");
        }
    }

    @Test
    void absoluteWritableDirectoryIsAcceptedInCloudProfile() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(tempDir.toString(), false, env("cloud"));

        String path = storage.save("avatars", "cloud.txt",
                new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)), 5);

        assertThat(path).isEqualTo("/uploads/avatars/cloud.txt");
        assertThat(Files.readString(tempDir.resolve("avatars/cloud.txt"))).isEqualTo("hello");
    }

    @Test
    void uncreatableDirectoryFailsFastInCloudProfile() throws Exception {
        // 父路径是一个普通文件：createDirectories 必然失败，等价于「卷没挂上」
        Path blocker = tempDir.resolve("not-a-directory.txt");
        Files.writeString(blocker, "block");
        Path brokenDir = blocker.resolve("uploads");

        assertThatThrownBy(() -> new LocalFileStorage(brokenDir.toString(), false, env("cloud")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("stellar.upload.dir");
    }

    @Test
    void uncreatableDirectoryIsToleratedOutsideProductionProfiles() {
        Path blocker = tempDir.resolve("not-a-directory-dev.txt");
        assertThatCode(() -> {
            Files.writeString(blocker, "block");
            new LocalFileStorage(blocker.resolve("uploads").toString(), false, env("dev"));
        }).doesNotThrowAnyException();
    }

    private static LocalFileStorage storage(String dir) {
        return new LocalFileStorage(dir, false, env("dev"));
    }

    private static MockEnvironment env(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }
}
