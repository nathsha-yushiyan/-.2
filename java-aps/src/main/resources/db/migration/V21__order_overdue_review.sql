-- 逾期核查是追加式人工记录；事实快照用于还原核查时看到的进度与计划占用。
CREATE TABLE order_overdue_review (
    id BIGINT NOT NULL AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    decision VARCHAR(40) NOT NULL,
    note VARCHAR(1000) NOT NULL,
    facts_json JSON NOT NULL,
    reviewer_id BIGINT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    INDEX idx_overdue_review_order (order_id, created_at, id),
    CONSTRAINT fk_overdue_review_order
        FOREIGN KEY (order_id) REFERENCES sales_order (id),
    CONSTRAINT fk_overdue_review_user
        FOREIGN KEY (reviewer_id) REFERENCES app_user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
