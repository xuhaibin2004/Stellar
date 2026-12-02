package com.stellarloft.common.util;

import java.io.IOException;
import java.io.InputStream;

/**
 * 图片类型检测：基于文件头魔数，而非扩展名（防止改扩展名的假图片）。
 * 支持 JPEG / PNG / WebP / GIF（GIF 为内容域轮次新增，服务帖子配图）。
 */
public final class ImageTypes {

    private ImageTypes() {
    }

    /**
     * @return "jpeg" / "png" / "webp" / "gif"，无法识别时返回 null
     */
    public static String detect(InputStream inputStream) throws IOException {
        if (inputStream == null) {
            return null;
        }
        byte[] header = inputStream.readNBytes(12);
        if (header.length < 3) {
            return null;
        }
        // JPEG: FF D8 FF
        if ((header[0] & 0xFF) == 0xFF && (header[1] & 0xFF) == 0xD8 && (header[2] & 0xFF) == 0xFF) {
            return "jpeg";
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (header.length >= 8
                && (header[0] & 0xFF) == 0x89 && header[1] == 0x50 && header[2] == 0x4E && header[3] == 0x47
                && header[4] == 0x0D && header[5] == 0x0A && header[6] == 0x1A && header[7] == 0x0A) {
            return "png";
        }
        // WebP: "RIFF" + 4 字节长度 + "WEBP"
        if (header.length >= 12
                && header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F'
                && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P') {
            return "webp";
        }
        // GIF: "GIF87a" / "GIF89a"（前 6 字节）
        if (header.length >= 6
                && header[0] == 'G' && header[1] == 'I' && header[2] == 'F' && header[3] == '8'
                && (header[4] == '7' || header[4] == '9') && header[5] == 'a') {
            return "gif";
        }
        return null;
    }

    /** 类型 → 文件扩展名；未知类型（含 null）返回 null */
    public static String extensionOf(String imageType) {
        if (imageType == null) {
            // switch (null) 会直接抛 NPE，这里按「未知类型」处理
            return null;
        }
        return switch (imageType) {
            case "jpeg" -> "jpg";
            case "png" -> "png";
            case "webp" -> "webp";
            case "gif" -> "gif";
            default -> null;
        };
    }
}
