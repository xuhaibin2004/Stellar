package com.stellarloft.governance.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.governance.entity.ModerationLog;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;

/**
 * 治理操作日志 Mapper。只插入与查询，不提供更新/删除方法的使用路径。
 */
public interface ModerationLogMapper extends BaseMapper<ModerationLog> {

    /**
     * 取该目标最近一条成功的指定治理动作（申诉提交时的 origin 快照与
     * {@code CONTENT_DELETE} 归属校验专用）。
     *
     * <p>{@code <script>} + {@code <foreach>} 展开动作白名单（集合为空会让 {@code IN ()} 语法错误，
     * 调用方必须先用 {@code AppealType#originActionsOf} 判空）；H2 与 MySQL 对
     * {@code ORDER BY id DESC LIMIT 1} 语法一致。
     *
     * @param actions 动作白名单（非空）
     * @return 最近一条成功日志；无匹配返回 {@code null}
     */
    @Select("<script>"
            + "SELECT * FROM t_moderation_log WHERE target_type = #{targetType} "
            + "AND target_id = #{targetId} AND status = 'SUCCESS' AND action IN "
            + "<foreach item='a' collection='actions' open='(' separator=',' close=')'>#{a}</foreach> "
            + "ORDER BY id DESC LIMIT 1"
            + "</script>")
    ModerationLog findLatestSuccess(@Param("targetType") String targetType,
                                    @Param("targetId") Long targetId,
                                    @Param("actions") Collection<String> actions);
}
