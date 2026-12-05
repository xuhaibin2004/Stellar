-- =============================================================
-- content 域全文索引（MySQL 专属，仅 dev / cloud profile 加载）
--
-- 为什么不进 V1__init_content.sql：FULLTEXT ... WITH PARSER ngram 是 MySQL 专有语法，
-- H2（MODE=MySQL）不支持；而 Flyway 会把一个 location 下所有脚本都跑一遍。
-- 因此拆到 db/migration-mysql，生产 profile 额外加载该 location，H2 测试只加载可移植基线。
-- =============================================================

ALTER TABLE t_post ADD FULLTEXT INDEX ft_post_title_content (title, content_md) WITH PARSER ngram;

ALTER TABLE t_question ADD FULLTEXT INDEX ft_question_title_content (title, content_md) WITH PARSER ngram;

ALTER TABLE t_answer ADD FULLTEXT INDEX ft_answer_content (content_md) WITH PARSER ngram;
