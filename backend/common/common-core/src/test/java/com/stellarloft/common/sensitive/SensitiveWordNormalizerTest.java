package com.stellarloft.common.sensitive;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 归一化器检查：NFKC 全半角/兼容字符、零宽隐形符剥离、小写、幂等性，
 * 以及「升级前既有配置的归一化结果不变」这条向后兼容约束。
 *
 * <p>幂等性不是学术要求：{@code SensitiveWordMatcher} 会先归一化词条、再归一化正文，
 * 而治理侧下发的词条本身也是归一化过的——若归一化不幂等，同一条规则在两条路径上
 * 会得到不同结果，表现为「后台试词命中、线上发帖不拦」这种最难查的故障。
 */
class SensitiveWordNormalizerTest {

    @Test
    @DisplayName("null / 空串归一为空串，不抛 NPE")
    void nullAndEmptyBecomeEmpty() {
        assertThat(SensitiveWordNormalizer.normalize(null)).isEmpty();
        assertThat(SensitiveWordNormalizer.normalize("")).isEmpty();
        assertThat(SensitiveWordNormalizer.normalizeWord(null)).isEmpty();
        assertThat(SensitiveWordNormalizer.normalizeWord("")).isEmpty();
    }

    @Test
    @DisplayName("normalize 不 trim，normalizeWord 先 trim")
    void normalizeKeepsSurroundingSpacesButNormalizeWordTrims() {
        assertThat(SensitiveWordNormalizer.normalize("  Spam  ")).isEqualTo("  spam  ");
        assertThat(SensitiveWordNormalizer.normalizeWord("  Spam  ")).isEqualTo("spam");
        assertThat(SensitiveWordNormalizer.normalizeWord("   ")).isEmpty();
    }

    @Test
    @DisplayName("NFKC：全角字母数字 → 半角，带圈/罗马数字 → 普通字符")
    void nfkcFoldsFullWidthAndCompatibilityCharacters() {
        assertThat(SensitiveWordNormalizer.normalize("Ｓｐａｍ")).isEqualTo("spam");
        assertThat(SensitiveWordNormalizer.normalize("２Ｂ")).isEqualTo("2b");
        assertThat(SensitiveWordNormalizer.normalize("①")).isEqualTo("1");
        assertThat(SensitiveWordNormalizer.normalize("Ⅳ")).isEqualTo("iv");
        // 全角空格 U+3000 也被折叠成半角空格
        assertThat(SensitiveWordNormalizer.normalize("a\u3000b")).isEqualTo("a b");
    }

    @Test
    @DisplayName("NFKC 可能让字符数膨胀（㍿ → 株式会社 4 字）：入库必须同时校验原文与归一化长度")
    void nfkcCanExpandCharacterCount() {
        assertThat(SensitiveWordNormalizer.normalize("㍿")).isEqualTo("株式会社");
        assertThat(SensitiveWordNormalizer.normalize("㍿")).hasSize(4);
    }

    @Test
    @DisplayName("六类零宽/隐形符全部剥离")
    void stripsEveryInvisibleCharacter() {
        assertThat(SensitiveWordNormalizer.normalize("赌\u200B博")).isEqualTo("赌博");
        assertThat(SensitiveWordNormalizer.normalize("赌\u200C博")).isEqualTo("赌博");
        assertThat(SensitiveWordNormalizer.normalize("赌\u200D博")).isEqualTo("赌博");
        assertThat(SensitiveWordNormalizer.normalize("赌\u2060博")).isEqualTo("赌博");
        assertThat(SensitiveWordNormalizer.normalize("赌\uFEFF博")).isEqualTo("赌博");
        assertThat(SensitiveWordNormalizer.normalize("赌\u00AD博")).isEqualTo("赌博");
        assertThat(SensitiveWordNormalizer.normalize("\uFEFF\u200B")).isEmpty();
    }

    @Test
    @DisplayName("小写化使用 Locale.ROOT：不受运行环境默认语言影响")
    void lowercasesWithRootLocale() {
        assertThat(SensitiveWordNormalizer.normalize("SPAM")).isEqualTo("spam");
        // 土耳其语环境用默认 Locale 会把 I 小写成 ı（U+0131），ROOT 必须给出 i + 组合点（U+0069 U+0307）
        assertThat(SensitiveWordNormalizer.normalize("İstanbul")).isEqualTo("i\u0307stanbul");
    }

    @Test
    @DisplayName("幂等：归一化两次与一次结果相同")
    void isIdempotent() {
        for (String raw : new String[]{"Ｓｐａｍ", "赌\u200B博", "  A b  ", "㍿", "广告"}) {
            String once = SensitiveWordNormalizer.normalize(raw);
            assertThat(SensitiveWordNormalizer.normalize(once)).as(raw).isEqualTo(once);
        }
    }

    @Test
    @DisplayName("升级前既有配置的归一化结果不变（向后兼容）")
    void keepsLegacyConfigSemantics() {
        assertThat(SensitiveWordNormalizer.normalizeWord("Spam")).isEqualTo("spam");
        assertThat(SensitiveWordNormalizer.normalizeWord("赌博")).isEqualTo("赌博");
        assertThat(SensitiveWordNormalizer.normalizeWord("广告")).isEqualTo("广告");
        assertThat(SensitiveWordNormalizer.normalizeWord(" a ")).isEqualTo("a");
        assertThat(SensitiveWordNormalizer.normalizeWord("违禁")).isEqualTo("违禁");
    }
}
