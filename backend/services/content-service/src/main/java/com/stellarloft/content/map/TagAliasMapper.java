package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.TagAlias;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.List;

/**
 * 标签别名表 Mapper（标签治理轮次新增）。仅 content 模块内部使用，其他模块请走 TagService。
 *
 * <p>别名只能指向规范标签：{@link #moveToTag} 用于合并时把源标签的全部别名改指向目标标签，
 * 不提供「别名指向别名」的能力（设计文档 5.3 I2）。
 */
public interface TagAliasMapper extends BaseMapper<TagAlias> {

    /**
     * 合并：源标签原有的别名整体改指向目标标签（设计文档 5.6 第 3 步 a）。
     * 别名与标签名的互斥由调用方在源标签行被删除后保证，这里只改 {@code tag_id}。
     */
    @Update("UPDATE t_tag_alias SET tag_id = #{targetTagId} WHERE tag_id = #{sourceTagId}")
    int moveToTag(@Param("sourceTagId") Long sourceTagId, @Param("targetTagId") Long targetTagId);

    /** 删除某个标签的全部别名（删除空标签时联动，设计文档 5.5） */
    @Update("DELETE FROM t_tag_alias WHERE tag_id = #{tagId}")
    int deleteByTagId(@Param("tagId") Long tagId);

    /** 批量取别名（后台分页组装用，禁止 N+1），按标签分组由调用方完成 */
    @Select("""
            <script>
            SELECT id, alias, tag_id, source, merged_from_tag_id, created_by, created_at AS create_time
            FROM t_tag_alias
            WHERE tag_id IN
            <foreach collection="tagIds" item="tagId" open="(" separator="," close=")">
              #{tagId}
            </foreach>
            ORDER BY tag_id ASC, id ASC
            </script>
            """)
    List<TagAlias> selectByTagIds(@Param("tagIds") Collection<Long> tagIds);

    /**
     * 别名解析：按别名查规范标签 ID。
     * 大小写不敏感由 utf8mb4_0900_ai_ci 排序规则保证，调用方不需要做大小写归一。
     *
     * <p>显式列出全部列并给时间列起别名 {@code create_time}：标签治理测试里别名列用
     * {@code VARCHAR_IGNORECASE} 模拟大小写不敏感，那种列比生产更宽，必须靠别名映射回
     * {@code LocalDateTime createdAt}。
     */
    @Select("""
            <script>
            SELECT id, alias, tag_id, source, merged_from_tag_id, created_by, created_at AS create_time
            FROM t_tag_alias
            WHERE alias IN
            <foreach collection="aliases" item="alias" open="(" separator="," close=")">
              #{alias}
            </foreach>
            </script>
            """)
    List<TagAlias> selectByAliases(@Param("aliases") Collection<String> aliases);

    /** 别名是否已存在（I1 校验；{@code excludeAliasId} 用于「改别名」场景排除自身） */
    @Select("""
            <script>
            SELECT COUNT(*) FROM t_tag_alias
            WHERE alias = #{alias}
            <if test="excludeAliasId != null"> AND id &lt;&gt; #{excludeAliasId}</if>
            </script>
            """)
    int countByAlias(@Param("alias") String alias, @Param("excludeAliasId") Long excludeAliasId);
}
