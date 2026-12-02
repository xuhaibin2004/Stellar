package com.stellarloft.governance.support;

import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Iterator;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * 测试用 {@link ObjectProvider} 桩：让「手工装配」的用例也能构造依赖可选 Bean 的服务。
 *
 * <p><b>为什么需要它</b>：{@code SensitiveWordServiceImpl} 对协调器与发布器用的是
 * {@link ObjectProvider}（而非直接注入）——那两个 Bean 在
 * {@code stellar.moderation.sensitive-lexicon.enabled=false} 或 Redis 关闭时根本不存在。
 * 纯 Mockito / 纯 MyBatis 手工装配的用例拿不到容器，就需要一个「什么都没有」或
 * 「只有一个实例」的 provider。
 *
 * <p>用 Spring 的 {@code StaticListableBeanFactory} 也能凑出来，但它的解析语义随版本变化；
 * 这里的实现只有 30 行且行为完全由本文件决定，用例读起来不需要额外的框架知识。
 */
public final class TestObjectProviders {

    private TestObjectProviders() {
    }

    /** 空 provider：{@code getIfAvailable()} 恒 {@code null}（模拟 Bean 不存在） */
    public static <T> ObjectProvider<T> empty() {
        return new StubObjectProvider<>(null);
    }

    /** 单实例 provider：{@code getIfAvailable()} 恒返回该实例 */
    public static <T> ObjectProvider<T> of(T instance) {
        return new StubObjectProvider<>(instance);
    }

    private static final class StubObjectProvider<T> implements ObjectProvider<T> {

        private final T instance;

        private StubObjectProvider(T instance) {
            this.instance = instance;
        }

        @Override
        public T getObject() {
            if (instance == null) {
                throw new NoSuchBeanDefinitionException("测试桩：没有该类型的 Bean");
            }
            return instance;
        }

        @Override
        public T getObject(Object... args) {
            return getObject();
        }

        @Override
        public T getIfAvailable() {
            return instance;
        }

        @Override
        public T getIfUnique() {
            return instance;
        }

        @Override
        public T getIfAvailable(Supplier<T> defaultSupplier) {
            return instance != null ? instance : defaultSupplier.get();
        }

        @Override
        public T getIfUnique(Supplier<T> defaultSupplier) {
            return instance != null ? instance : defaultSupplier.get();
        }

        @Override
        public Iterator<T> iterator() {
            return stream().iterator();
        }

        @Override
        public Stream<T> stream() {
            return instance == null ? Stream.empty() : Stream.of(instance);
        }

        @Override
        public Stream<T> orderedStream() {
            return stream();
        }
    }
}
