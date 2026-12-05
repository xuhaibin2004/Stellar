CREATE TABLE t_view_flush_receipt (
    receipt_token VARCHAR(64) NOT NULL,
    content_type VARCHAR(16) NOT NULL,
    content_id BIGINT NOT NULL,
    delta BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL,
    applied_at DATETIME(3) NULL,
    PRIMARY KEY (receipt_token),
    KEY idx_view_flush_content (content_type, content_id, created_at),
    KEY idx_view_flush_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='浏览增量回刷幂等回执';
