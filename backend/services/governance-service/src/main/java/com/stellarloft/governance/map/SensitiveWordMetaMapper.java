package com.stellarloft.governance.map;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 敏感词词库版本元数据 Mapper（{@code t_sensitive_word_meta}，固定单行 {@code id = 1}）。
 *
 * <p><b>为什么不建 entity</b>：这张表只有 {@code (id, version, updated_at)} 三个标量，
 * 没有业务语义，也不参与任何对外契约。为它硬凑一个 Entity + Converter 只会让
 * {@code ArchitectureGateTest#everyEntityHasConverter} 多一条无意义约束。
 * 因此这里只放标量注解 SQL。
 *
 * <p><b>为什么版本号必须走这一行</b>：{@link #selectVersionForUpdate()} 是每个写事务的
 * <b>第一条语句</b>，它对 {@code id = 1} 取 InnoDB 排他行锁并持有到提交。这从数据库层面
 * 把「词表变更的提交顺序」与「版本号递增顺序」绑死：先拿到锁的一方先写完并提交 {@code v+1}，
 * 后一方必然在它提交之后才看到最新词表并生成 {@code v+2}。既消除版本倒挂，也顺带消除了
 * 「并发导入同一个归一化词」的校验竞态。
 *
 * <p>不用 {@code MAX(updated_at)} 或 {@code COUNT(*)} 充当版本号的原因见 README：
 * {@code DATETIME} 只精确到秒且存在「先生成时间戳、后提交」的倒挂；{@code COUNT(*)} 对
 * 「改词」与「一启一停」完全失真。
 */
@Mapper
public interface SensitiveWordMetaMapper {

    /** 当前版本号；迁移未建表或元数据缺行时返回 {@code null} */
    @Select("SELECT version FROM t_sensitive_word_meta WHERE id = 1")
    Long selectVersion();

    /** 最近变更时间（仅观测用）；元数据缺行时返回 {@code null} */
    @Select("SELECT updated_at FROM t_sensitive_word_meta WHERE id = 1")
    LocalDateTime selectUpdatedAt();

    /**
     * 写事务的第一条语句：拿 {@code id = 1} 的排他行锁，持有到事务提交。
     *
     * <p>返回 {@code null} 表示元数据缺行（非迁移路径部署），调用方按版本 {@code 0} 处理，
     * 并在递增时走 {@link #insertVersion(long)} 自愈。
     */
    @Select("SELECT version FROM t_sensitive_word_meta WHERE id = 1 FOR UPDATE")
    Long selectVersionForUpdate();

    /**
     * 版本号 {@code +1}。
     *
     * <p>显式写 {@code updated_at = CURRENT_TIMESTAMP} 而不是依赖 MySQL 的
     * {@code ON UPDATE}：H2 对 {@code ON UPDATE} 的支持随版本而变，显式赋值让两个库行为一致。
     *
     * @return 1 正常；0 表示元数据缺行
     */
    @Update("UPDATE t_sensitive_word_meta SET version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = 1")
    int incrementVersion();

    /** 元数据缺行时的自愈插入（固定 {@code id = 1}） */
    @Insert("INSERT INTO t_sensitive_word_meta (id, version) VALUES (1, #{version})")
    int insertVersion(@Param("version") long version);
}
