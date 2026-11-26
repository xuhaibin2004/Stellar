package com.stellarloft.common.api;

import java.util.List;

/**
 * 分页查询通用结构，与前端 PageResult 类型对齐。
 * page 从 1 开始，pageSize 默认 10、上限 50（分页插件 maxLimit 兜底）。
 *
 * <p>注意：字段用 int 而非 long —— 全局 Jackson 规则把 Long/long 序列化为字符串
 * （服务于雪花 ID 的 JS 精度安全），分页元数据必须是 JSON 数字（total/page/pageSize），
 * 与 LoginResponse.expiresIn 的处理同理。
 *
 * <p>本类不依赖 MyBatis-Plus：契约模块只描述分页结果形状。
 * 把 {@code IPage} 转成 {@code PageResult} 的适配器位于 common-web：
 * {@code com.stellarloft.common.web.PageResults#from}。
 */
public record PageResult<T>(List<T> list, int total, int page, int pageSize) {
}
