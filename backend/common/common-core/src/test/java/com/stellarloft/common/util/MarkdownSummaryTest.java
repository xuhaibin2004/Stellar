package com.stellarloft.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MarkdownSummaryTest {

    @Test
    @DisplayName("空正文返回空字符串")
    void blankInput() {
        assertThat(MarkdownSummary.of(null)).isEmpty();
        assertThat(MarkdownSummary.of("")).isEmpty();
        assertThat(MarkdownSummary.of("   \n  ")).isEmpty();
    }

    @Test
    @DisplayName("围栏代码块整体移除（``` 与 ~~~，允许缩进）")
    void removesFencedCodeBlocks() {
        String md = "前文\n\n```java\nint a = 1;\nSystem.out.println(a);\n```\n\n后文";
        assertThat(MarkdownSummary.of(md)).isEqualTo("前文 后文");

        String tilde = "前文\n\n~~~\ncode line\n~~~\n后文";
        assertThat(MarkdownSummary.of(tilde)).isEqualTo("前文 后文");

        String indented = "前文\n\n  ```sql\n  SELECT 1;\n  ```\n后文";
        assertThat(MarkdownSummary.of(indented)).isEqualTo("前文 后文");
    }

    @Test
    @DisplayName("未闭合围栏：从围栏行删到结尾")
    void removesUnclosedFence() {
        assertThat(MarkdownSummary.of("前文\n\n```java\nint a = 1;"))
                .isEqualTo("前文");
    }

    @Test
    @DisplayName("行内代码内容移除")
    void removesInlineCode() {
        assertThat(MarkdownSummary.of("用 `Stream.map()` 转换")).isEqualTo("用 转换");
    }

    @Test
    @DisplayName("链接保留文字；图片去掉 URL 保留 alt 文字；自动链接移除")
    void keepsLinkTextOnly() {
        assertThat(MarkdownSummary.of("见 [Spring 官网](https://spring.io) 说明")).isEqualTo("见 Spring 官网 说明");
        assertThat(MarkdownSummary.of("图：![架构图](/uploads/posts/a.png) 完")).isEqualTo("图：架构图 完");
        assertThat(MarkdownSummary.of("图：![]( /uploads/a.png ) 完")).isEqualTo("图： 完");
        assertThat(MarkdownSummary.of("访问 <https://example.com/x> 了解")).isEqualTo("访问 了解");
    }

    @Test
    @DisplayName("标题/列表/引用/强调/分隔线标记剥离")
    void stripsBlockMarkers() {
        String md = "## 二级标题\n- 列表项甲\n1. 有序项\n> 引用一句\n**加粗**与*斜体*与~~删除~~\n---\n下一行";
        assertThat(MarkdownSummary.of(md)).isEqualTo("二级标题 列表项甲 有序项 引用一句 加粗与斜体与删除 下一行");
    }

    @Test
    @DisplayName("空白（含空行）折叠为单个空格")
    void collapsesWhitespace() {
        String md = "第一段\n\n\n第二段   多个空格\n\n第三段";
        assertThat(MarkdownSummary.of(md)).isEqualTo("第一段 第二段 多个空格 第三段");
    }

    @Test
    @DisplayName("截断到 180 个 code point，超出追加省略号")
    void truncatesAt180CodePoints() {
        String exact = "字".repeat(180);
        assertThat(MarkdownSummary.of(exact)).hasSize(180);

        String longer = "字".repeat(200);
        String truncated = MarkdownSummary.of(longer);
        assertThat(truncated).hasSize(181);
        assertThat(truncated).endsWith("…");

        // 中英混排截断位置：181 个码点 → 保留前 180 个（丢末尾「试」）再追加省略号
        String mixed = "a".repeat(175) + "中文截断测试";
        assertThat(MarkdownSummary.of(mixed)).isEqualTo("a".repeat(175) + "中文截断测…");
    }

    @Test
    @DisplayName("emoji 按 code point 截断，不产生半个代理对")
    void truncatesEmojiSafely() {
        String md = "😀".repeat(200);
        String summary = MarkdownSummary.of(md);
        // 180 个完整 emoji（UTF-16 各占 2 char）+ 1 个省略号
        assertThat(summary.codePoints().count()).isEqualTo(181);
        assertThat(summary).endsWith("…");
        assertThat(summary.substring(0, 360)).isEqualTo("😀".repeat(180));
    }

    @Test
    @DisplayName("真实感示例：代码块+列表+链接的完整摘要")
    void realisticSample() {
        String md = """
                # MyBatis-Plus 分页实战

                升级到 3.5.9 之后分页插件拆分了：

                ```xml
                <dependency>mybatis-plus-jsqlparser</dependency>
                ```

                1. 引入依赖
                2. 配置拦截器
                3. 参考 [官方文档](https://baomidou.com)

                > 记得设置 maxLimit。
                """;
        assertThat(MarkdownSummary.of(md))
                .isEqualTo("MyBatis-Plus 分页实战 升级到 3.5.9 之后分页插件拆分了： 引入依赖 配置拦截器 参考 官方文档 记得设置 maxLimit。");
    }
}
