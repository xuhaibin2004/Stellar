package com.stellarloft.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 图片魔数检测：只认文件头，不看扩展名。
 */
class ImageTypesTest {

    @Test
    @DisplayName("识别 JPEG 魔数（FF D8 FF）")
    void detectJpeg() throws IOException {
        byte[] bytes = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0};
        assertThat(ImageTypes.detect(new ByteArrayInputStream(bytes))).isEqualTo("jpeg");
        assertThat(ImageTypes.extensionOf("jpeg")).isEqualTo("jpg");
    }

    @Test
    @DisplayName("识别 PNG 魔数（89 50 4E 47 0D 0A 1A 0A）")
    void detectPng() throws IOException {
        byte[] bytes = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0};
        assertThat(ImageTypes.detect(new ByteArrayInputStream(bytes))).isEqualTo("png");
        assertThat(ImageTypes.extensionOf("png")).isEqualTo("png");
    }

    @Test
    @DisplayName("识别 WebP 魔数（RIFF....WEBP）")
    void detectWebp() throws IOException {
        byte[] bytes = "RIFF\0\0\0\0WEBPVP8 ".getBytes(StandardCharsets.US_ASCII);
        assertThat(ImageTypes.detect(new ByteArrayInputStream(bytes))).isEqualTo("webp");
        assertThat(ImageTypes.extensionOf("webp")).isEqualTo("webp");
    }

    @Test
    @DisplayName("纯文本（改扩展名的假图片）返回 null")
    void rejectText() throws IOException {
        byte[] bytes = "hello, this is not an image at all".getBytes(StandardCharsets.UTF_8);
        assertThat(ImageTypes.detect(new ByteArrayInputStream(bytes))).isNull();
    }

    @Test
    @DisplayName("过短内容返回 null")
    void rejectTooShort() throws IOException {
        assertThat(ImageTypes.detect(new ByteArrayInputStream(new byte[]{(byte) 0xFF, (byte) 0xD8}))).isNull();
        assertThat(ImageTypes.detect(new ByteArrayInputStream(new byte[0]))).isNull();
    }

    @Test
    @DisplayName("识别 GIF87a / GIF89a 魔数（内容域轮次新增）")
    void detectGif() throws IOException {
        assertThat(ImageTypes.detect(new ByteArrayInputStream("GIF87a rest".getBytes(StandardCharsets.US_ASCII))))
                .isEqualTo("gif");
        assertThat(ImageTypes.detect(new ByteArrayInputStream("GIF89a rest".getBytes(StandardCharsets.US_ASCII))))
                .isEqualTo("gif");
        assertThat(ImageTypes.extensionOf("gif")).isEqualTo("gif");
    }

    @Test
    @DisplayName("GIF 字样但版本位不对 → null")
    void rejectBadGifVersion() throws IOException {
        assertThat(ImageTypes.detect(new ByteArrayInputStream("GIF86a rest".getBytes(StandardCharsets.US_ASCII))))
                .isNull();
        assertThat(ImageTypes.detect(new ByteArrayInputStream("GIF89 rest".getBytes(StandardCharsets.US_ASCII))))
                .isNull();
    }

    @Test
    @DisplayName("null 输入不抛 NPE：detect(null) 与 extensionOf(null) 均返回 null")
    void nullInputsAreTolerated() throws IOException {
        assertThat(ImageTypes.detect(null)).isNull();
        // switch (null) 会抛 NPE，必须显式判空
        assertThat(ImageTypes.extensionOf(null)).isNull();
    }

    @Test
    @DisplayName("未知类型返回 null")
    void unknownTypeHasNoExtension() {
        assertThat(ImageTypes.extensionOf("bmp")).isNull();
        assertThat(ImageTypes.extensionOf("")).isNull();
    }
}
