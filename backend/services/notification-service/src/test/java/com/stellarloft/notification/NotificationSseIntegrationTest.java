package com.stellarloft.notification;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.stellarloft.notification.service.NotificationService;
import com.stellarloft.notification.service.NotificationStreamService;
import com.stellarloft.security.JwtTokenProvider;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * SSE 真实 Tomcat 端到端集成测试（ERR-03 / ERR-02 / ERR-04）：
 * 验证 JWT 鉴权建连、首帧 unread、实时推送事件、第 6 连接挤占及断连全过程零 ERROR 日志；
 * 以及 announcement_popup 全站广播到所有在线用户且零 t_notification 写扩散。
 */
@SpringBootTest(
        classes = StellarNotificationApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.profiles.active=dev",
                "spring.cloud.nacos.discovery.enabled=false",
                "stellar.redis.enabled=false",
                "spring.flyway.enabled=false",
                "spring.task.scheduling.enabled=false",
                // 冒烟环境没有 governance 服务：保留一次必然失败的启动首拉（证明 Feign Supplier 已接线），
                // 但关掉退避重试与周期对账，避免测试日志刷屏与不确定时序
                "stellar.moderation.sensitive-lexicon.sync-enabled=false",
                "stellar.moderation.sensitive-lexicon.startup-retries=false",
                "spring.datasource.url=jdbc:h2:mem:sse_it;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
class NotificationSseIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private NotificationStreamService notificationStreamService;

    @MockitoBean
    private NotificationService notificationService;

    @Test
    void streamsUnreadPushesLiveEventEvictsSixthConnectionAndLogsZeroErrors() throws Exception {
        long userId = 9001L;
        when(notificationService.countUnread(userId)).thenReturn(7);
        String token = jwtTokenProvider.createAccessToken(userId, "USER");

        Logger rootLogger = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> errorWatcher = new ListAppender<>();
        errorWatcher.start();
        rootLogger.addAppender(errorWatcher);

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        List<HttpResponse<java.io.InputStream>> openStreams = new ArrayList<>();
        try {
            // 1. 建立第 1 条连接，读取首帧 event:unread + data:{"count":7}
            HttpResponse<java.io.InputStream> first = openStream(client, token);
            openStreams.add(first);
            assertThat(first.statusCode()).isEqualTo(200);

            BufferedReader firstReader = new BufferedReader(
                    new InputStreamReader(first.body(), StandardCharsets.UTF_8));
            StringBuilder initialFrame = new StringBuilder();
            String line;
            while ((line = firstReader.readLine()) != null) {
                if (line.isEmpty() && initialFrame.length() > 0) {
                    break;
                }
                initialFrame.append(line).append('\n');
            }
            assertThat(initialFrame.toString())
                    .contains("event:unread")
                    .contains("data:{\"count\":7}");

            // 2. 在已建立长连接上实时投递一条消息事件
            notificationStreamService.deliver(userId, "message", "{\"conversationId\":123}");
            StringBuilder pushedFrame = new StringBuilder();
            while ((line = firstReader.readLine()) != null) {
                if (line.isEmpty() && pushedFrame.length() > 0) {
                    break;
                }
                pushedFrame.append(line).append('\n');
            }
            assertThat(pushedFrame.toString())
                    .contains("event:message")
                    .contains("data:{\"conversationId\":123}");

            // 3. 连续打开第 2–6 条连接触发最旧连接挤占，第 1 条连接的流正常结束而非 500/ERROR
            for (int i = 0; i < NotificationStreamService.MAX_CONNECTIONS_PER_USER; i++) {
                HttpResponse<java.io.InputStream> extra = openStream(client, token);
                assertThat(extra.statusCode()).isEqualTo(200);
                openStreams.add(extra);
            }
            // 等待第 1 条被 completeQuietly 的连接流自然走到 EOF
            assertThat(firstReader.readLine()).isNull();

            // 主动关闭客户端剩余连接并给异步分发短暂收尾窗口，验证 DispatcherType.ASYNC/ERROR 零 ERROR
            for (HttpResponse<java.io.InputStream> resp : openStreams) {
                resp.body().close();
            }
            Thread.sleep(200L);

            assertThat(errorWatcher.list)
                    .filteredOn(event -> event.getLevel() == Level.ERROR)
                    .isEmpty();
        } finally {
            for (HttpResponse<java.io.InputStream> resp : openStreams) {
                try {
                    resp.body().close();
                } catch (Exception ignored) {
                }
            }
            rootLogger.detachAppender(errorWatcher);
        }
    }

    @Test
    void announcementPopupBroadcastReachesEveryConnectedUserWithoutNotificationWrites() throws Exception {
        // stellar.redis.enabled=false：broadcast 退化为本地 deliverBroadcast，扇出给本机全部在线连接
        long userA = 9101L;
        long userB = 9102L;
        when(notificationService.countUnread(userA)).thenReturn(0);
        when(notificationService.countUnread(userB)).thenReturn(0);

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        List<HttpResponse<java.io.InputStream>> openStreams = new ArrayList<>();
        try {
            HttpResponse<java.io.InputStream> streamA =
                    openStream(client, jwtTokenProvider.createAccessToken(userA, "USER"));
            openStreams.add(streamA);
            HttpResponse<java.io.InputStream> streamB =
                    openStream(client, jwtTokenProvider.createAccessToken(userB, "USER"));
            openStreams.add(streamB);

            notificationStreamService.broadcast("announcement_popup",
                    Map.of("announcementId", 1, "title", "维护公告"));

            BufferedReader readerA = new BufferedReader(
                    new InputStreamReader(streamA.body(), StandardCharsets.UTF_8));
            BufferedReader readerB = new BufferedReader(
                    new InputStreamReader(streamB.body(), StandardCharsets.UTF_8));
            // 每个连接先读到建连首帧 unread，再到弹窗帧（per-connection 串行写保证顺序）
            assertThat(readFrame(readerA)).contains("event:unread");
            assertThat(readFrame(readerB)).contains("event:unread");
            assertThat(readFrame(readerA))
                    .contains("event:announcement_popup")
                    .contains("维护公告");
            assertThat(readFrame(readerB))
                    .contains("event:announcement_popup")
                    .contains("维护公告");

            // 弹窗广播绝不写 t_notification：除建连 unread 计数查询外，NotificationService 零交互
            verify(notificationService).countUnread(userA);
            verify(notificationService).countUnread(userB);
            verifyNoMoreInteractions(notificationService);
        } finally {
            for (HttpResponse<java.io.InputStream> resp : openStreams) {
                try {
                    resp.body().close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** 读到一个 SSE 帧（空行边界为止），供弹窗广播断言使用。 */
    private String readFrame(BufferedReader reader) throws Exception {
        StringBuilder frame = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty() && frame.length() > 0) {
                break;
            }
            frame.append(line).append('\n');
        }
        return frame.toString();
    }

    private HttpResponse<java.io.InputStream> openStream(HttpClient client, String token) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/api/notifications/stream"))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "text/event-stream")
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofInputStream());
    }
}
