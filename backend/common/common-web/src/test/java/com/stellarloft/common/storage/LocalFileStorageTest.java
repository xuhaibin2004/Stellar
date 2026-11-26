package com.stellarloft.common.storage;

import com.stellarloft.common.api.BizException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalFileStorageTest {

    @TempDir
    Path tempDir;

    @Test
    void saveAndDeleteAreScopedToStorageRoot() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(tempDir.toString());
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
        LocalFileStorage storage = new LocalFileStorage(tempDir.toString());

        storage.delete("/uploads/../outside-storage-test.txt");

        assertThat(Files.exists(outside)).isTrue();
        Files.deleteIfExists(outside);
    }

    @Test
    void saveRejectsFilenameTraversalAcrossCategory() {
        LocalFileStorage storage = new LocalFileStorage(tempDir.toString());

        assertThatThrownBy(() -> storage.save("avatars", "../posts/a.txt",
                new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)), 5))
                .isInstanceOf(BizException.class);
        assertThat(Files.exists(tempDir.resolve("posts/a.txt"))).isFalse();
    }

    @Test
    void saveRejectsCategoryTraversalAndAbsoluteFilename() {
        LocalFileStorage storage = new LocalFileStorage(tempDir.toString());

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
        LocalFileStorage storage = new LocalFileStorage(tempDir.toString());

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
        LocalFileStorage storage = new LocalFileStorage(tempDir.toString());

        storage.delete("/uploads/avatars/../posts/a.txt");

        assertThat(Files.exists(target)).isTrue();
    }

    @Test
    void deleteIgnoresExternalUrlAndMissingFile() {
        LocalFileStorage storage = new LocalFileStorage(tempDir.toString());

        storage.delete("https://avatars.githubusercontent.com/u/1.png");
        storage.delete("/uploads/avatars/missing.png");
    }
}
