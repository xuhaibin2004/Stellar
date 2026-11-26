package com.stellarloft.mail.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 服务分层门禁：controller / service(impl) / map 三层，跨服务仅允许 api / event 契约，实体必须有 converter。
 *
 * <p>源码扫描而非反射，目的是在 CI 的 verify 阶段尽早拦住结构回退。
 */
class ArchitectureGateTest {

    private static final Set<String> SERVICES = Set.of("mail", "identity", "content", "governance", "notification");
    private static final Pattern CROSS_IMPORT = Pattern.compile(
            "^import com\\.stellarloft\\.(mail|identity|content|governance|notification)\\.([A-Za-z0-9_]+)\\.");

    @Test
    void controllersServicesAndMappersLiveInTheirLayers() throws IOException {
        for (Path file : serviceJavaFiles()) {
            String name = file.getFileName().toString();
            String path = file.toString().replace('\\', '/');
            if (name.endsWith("Controller.java")) {
                assertTrue(path.contains("/controller/"), "Controller 必须在 controller 包: " + path);
            }
            if (name.endsWith("ServiceImpl.java")) {
                assertTrue(path.contains("/service/impl/"), "ServiceImpl 必须在 service/impl 包: " + path);
            }
            if (name.endsWith("Mapper.java")) {
                assertTrue(path.contains("/map/"), "Mapper 必须在 map 包: " + path);
            }
        }
    }

    @Test
    void controllersDoNotTouchMappersDirectly() throws IOException {
        for (Path file : serviceJavaFiles()) {
            String path = file.toString().replace('\\', '/');
            if (!path.contains("/controller/")) {
                continue;
            }
            String text = Files.readString(file);
            assertFalse(text.contains("import com.stellarloft." + serviceOf(path) + ".map."),
                    "Controller 不应直接依赖 Mapper: " + path);
        }
    }

    @Test
    void crossServiceImportsAreContractsOnly() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path file : serviceJavaFiles()) {
            String own = serviceOf(file.toString().replace('\\', '/'));
            for (String line : Files.readAllLines(file)) {
                Matcher matcher = CROSS_IMPORT.matcher(line);
                if (!matcher.find()) {
                    continue;
                }
                String target = matcher.group(1);
                String layer = matcher.group(2);
                if (!target.equals(own) && !"api".equals(layer) && !"event".equals(layer)) {
                    violations.add(file.getFileName() + " -> " + line.trim());
                }
            }
        }
        assertTrue(violations.isEmpty(), "跨服务只允许 api/event 契约: " + violations);
    }

    @Test
    void everyEntityHasConverter() throws IOException {
        Map<String, Map<String, String>> special = Map.of(
                "mail", Map.of("EmailUnsubscribeToken", "EmailUnsubscribeConverter"),
                "notification", Map.of(
                        "NotificationDigestItem", "NotificationDigestConverter",
                        "NotificationDigestSetting", "NotificationDigestConverter"));
        List<String> missing = new ArrayList<>();
        for (String service : SERVICES) {
            Path base = servicesRoot().resolve(service + "-service")
                    .resolve("src/main/java/com/stellarloft/" + service);
            Path entityDir = base.resolve("entity");
            if (!Files.exists(entityDir)) {
                continue;
            }
            Set<String> converters = listBaseNames(base.resolve("converter"));
            assertFalse(converters.isEmpty(), service + " 缺少 converter 包");
            for (String entity : listBaseNames(entityDir)) {
                String expected = special.getOrDefault(service, Map.of())
                        .getOrDefault(entity, entity + "Converter");
                if (!converters.contains(expected)) {
                    missing.add(service + ":" + entity + " -> " + expected);
                }
            }
        }
        assertTrue(missing.isEmpty(), "实体缺少 converter: " + missing);
    }

    private static List<Path> serviceJavaFiles() throws IOException {
        List<Path> files = new ArrayList<>();
        for (String service : SERVICES) {
            Path src = servicesRoot().resolve(service + "-service").resolve("src/main/java");
            if (!Files.exists(src)) {
                continue;
            }
            try (Stream<Path> stream = Files.walk(src)) {
                files.addAll(stream.filter(path -> path.toString().endsWith(".java")).toList());
            }
        }
        return files;
    }

    private static Set<String> listBaseNames(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return Set.of();
        }
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.filter(path -> path.toString().endsWith(".java"))
                    .map(path -> path.getFileName().toString().replace(".java", ""))
                    .collect(Collectors.toSet());
        }
    }

    private static String serviceOf(String path) {
        for (String service : SERVICES) {
            if (path.contains("/com/stellarloft/" + service + "/")) {
                return service;
            }
        }
        throw new IllegalArgumentException("无法识别服务: " + path);
    }

    private static Path servicesRoot() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve("services");
            if (Files.isDirectory(candidate) && Files.isDirectory(candidate.resolve("mail-service"))) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("找不到 backend/services 目录");
    }
}
