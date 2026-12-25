ALTER TABLE item
    ADD COLUMN listed_at DATETIME(6) AS (COALESCE(LEAST(published_at, collected_at), collected_at)) STORED NOT NULL,
    ADD INDEX idx_item_listed_at_id (listed_at, id);

SET SESSION innodb_ft_enable_stopword = OFF;

ALTER TABLE item ADD FULLTEXT INDEX ftx_item_title_summary (title, summary) WITH PARSER ngram;

SET SESSION innodb_ft_enable_stopword = DEFAULT;
