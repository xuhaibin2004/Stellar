package com.stellarloft.content.config;

import com.stellarloft.content.StellarLoftApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * {@code /uploads/**} 的<b>真实过滤链</b>边界：帖子配图必须能被浏览器 {@code <img>} 匿名加载，
 * 但上传 / 删除这类写操作绝不能匿名可用（否则任何人都能往共享目录写文件或删别人的图）。
 */
@SpringBootTest(
        classes = StellarLoftApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.profiles.active=dev",
                "spring.cloud.nacos.discovery.enabled=false",
                "stellar.redis.enabled=false",
                "spring.flyway.enabled=false",
                "spring.task.scheduling.enabled=false",
                "stellar.moderation.sensitive-lexicon.sync-enabled=false",
                "stellar.moderation.sensitive-lexicon.startup-retries=false",
                "spring.datasource.url=jdbc:h2:mem:security_upload;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
@AutoConfigureMockMvc
class ContentUploadSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void anonymousReadOfPostImagesIsAllowed() throws Exception {
        // 浏览器 <img> 不带 Authorization：只要不是 401/403 就说明放行（文件不存在会是 404）
        assertThat(status(get("/uploads/posts/2026/01/demo.png"))).isNotIn(401, 403);
        assertThat(status(head("/uploads/posts/2026/01/demo.png"))).isNotIn(401, 403);
    }

    @Test
    void anonymousWriteOnUploadsIsRejected() throws Exception {
        assertThat(status(post("/uploads/posts/2026/01/demo.png"))).isIn(401, 403);
        assertThat(status(delete("/uploads/posts/2026/01/demo.png"))).isIn(401, 403);
        // PUT / PATCH 同样不能匿名
        assertThat(status(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/uploads/posts/2026/01/demo.png"))).isIn(401, 403);
    }

    private int status(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return mockMvc.perform(request).andReturn().getResponse().getStatus();
    }
}
