-- =============================================================
-- V10：全站搜索的 FULLTEXT 索引（MySQL ngram 解析器）
-- 只加索引：不加表 / 不加列 / 不写种子数据；历史行由 MySQL 自动进入索引。
-- ngram_token_size 依赖 MySQL 服务器默认值 2（本机已确认），
-- 迁移脚本不能修改服务器变量；若 SHOW PLUGINS 里 ngram 不是 ACTIVE，
-- 迁移会失败，此时应停下确认环境，不要去掉 WITH PARSER（去掉后中文检索不可用）。
--
-- 索引列与 MATCH 列必须完全一致，否则 MySQL 报 1191：
--   帖子 / 问题 -> MATCH(title, content_md)
--   回答       -> MATCH(content_md)
-- 不给 summary 建索引：摘要会删掉代码与部分 Markdown，用它匹配会漏结果。
-- ALTER TABLE ... ADD FULLTEXT 会重建表（demo 数据量小），只需执行一次。
-- =============================================================

ALTER TABLE t_post
    ADD FULLTEXT INDEX ft_post_title_content (title, content_md) WITH PARSER ngram;

ALTER TABLE t_question
    ADD FULLTEXT INDEX ft_question_title_content (title, content_md) WITH PARSER ngram;

ALTER TABLE t_answer
    ADD FULLTEXT INDEX ft_answer_content (content_md) WITH PARSER ngram;
