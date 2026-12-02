package com.stellarloft.governance.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.governance.entity.SensitiveWord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 敏感词词条 Mapper（{@code t_sensitive_word}）。
 *
 * <p>基础 CRUD 由 {@link BaseMapper} 覆盖（后台列表分页、按 id 取行、物理删除）；
 * 快照读取、归一化冲突预检、批量存在性预检与「条件启停」用注解 SQL 表达。
 *
 * <p><b>为什么启停必须条件更新</b>：{@code WHERE is_active <> #{active}} 让「已是目标状态」
 * 影响 0 行。幂等语义（不重复递增版本、不重复写审计、不重复广播）就靠影响行数判定，
 * 而不是先查后写——后者在并发下会漏判。
 */
@Mapper
public interface SensitiveWordMapper extends BaseMapper<SensitiveWord> {

    /**
     * 快照专用：只取编译自动机需要的四列。
     *
     * <p>刻意不 {@code SELECT *}：原文 {@code word}、备注 {@code remark}、操作人这些字段
     * 与「下发规则」无关，多取一列就多一次把敏感原文带进快照构造过程的机会。
     * 排序按 {@code id} 保证同一版本的快照内容稳定（便于对账排查）。
     */
    @Select("SELECT id, normalized_word, match_mode, category FROM t_sensitive_word "
            + "WHERE is_active = 1 ORDER BY id ASC")
    List<SensitiveWord> selectActiveRules();

    /** 归一化冲突预检（唯一键 {@code uk_sensitive_word_norm} 是第二道防线） */
    @Select("SELECT * FROM t_sensitive_word WHERE normalized_word = #{normalizedWord}")
    SensitiveWord selectByNormalizedWord(@Param("normalizedWord") String normalizedWord);

    /**
     * 批量导入的存在性预检：一次往返查回已占用的归一化词。
     *
     * <p>调用方必须保证 {@code words} 非空——空集合会生成 {@code IN ()} 语法错误。
     */
    @Select("<script>SELECT normalized_word FROM t_sensitive_word WHERE normalized_word IN "
            + "<foreach collection='words' item='w' open='(' separator=',' close=')'>#{w}</foreach>"
            + "</script>")
    List<String> selectExistingNormalizedWords(@Param("words") List<String> words);

    /**
     * 条件启停：只有状态真正翻转才影响 1 行。
     *
     * @return 1 表示本次真的翻转了状态；0 表示行不存在或已是目标状态
     */
    @Update("UPDATE t_sensitive_word SET is_active = #{active}, updated_by = #{operatorId} "
            + "WHERE id = #{id} AND is_active <> #{active}")
    int updateActiveById(@Param("id") Long id, @Param("active") int active, @Param("operatorId") Long operatorId);

    /**
     * 编辑词面 / 分类 / 匹配模式 / 备注（<b>不动</b> {@code is_active}、{@code source}、{@code created_by}）。
     *
     * <p><b>为什么不用 {@code updateById}</b>：MyBatis-Plus 的 {@code updateById} 按 {@code NOT_NULL}
     * 策略生成 SET，传 {@code null} 的字段会被整列跳过——于是「清空备注」永远清不掉。
     * 这里显式列出每一列，并把 {@code remark} 标上 {@code jdbcType=VARCHAR}，
     * 才能真的把 {@code NULL} 写进去（MyBatis 默认的 {@code jdbcTypeForNull=OTHER}
     * 在部分驱动上会直接报「未知数据类型」）。
     *
     * <p>顺带一个收益：不使用 {@code LambdaUpdateWrapper} 就绕开了 MyBatis-Plus 的静态
     * lambda 缓存，本方法因此可以在纯 Mockito 用例里被验证（缓存只在真实 MP 容器里初始化）。
     *
     * @return 影响行数（正常为 1；行已被并发删除时为 0）
     */
    @Update("UPDATE t_sensitive_word SET word = #{row.word}, normalized_word = #{row.normalizedWord}, "
            + "category = #{row.category}, match_mode = #{row.matchMode}, "
            + "remark = #{row.remark,jdbcType=VARCHAR}, updated_by = #{row.updatedBy}, "
            + "updated_at = #{row.updatedAt} WHERE id = #{row.id}")
    int updateWordById(@Param("row") SensitiveWord row);

    /** 状态巡检计数：{@code active = 1} 取启用数，{@code 0} 取停用数 */
    @Select("SELECT COUNT(*) FROM t_sensitive_word WHERE is_active = #{active}")
    long countByActive(@Param("active") int active);
}
