CREATE TABLE category (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(100) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_category_name UNIQUE (name)
);

CREATE TABLE source (
    id BIGINT NOT NULL AUTO_INCREMENT,
    type VARCHAR(20) NOT NULL,
    name VARCHAR(200) NOT NULL,
    site_url VARCHAR(2048) NOT NULL,
    feed_url VARCHAR(768) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    category_id BIGINT NOT NULL,
    etag VARCHAR(512),
    last_modified VARCHAR(64),
    next_fetch_at DATETIME(6) NOT NULL,
    consecutive_failures INT NOT NULL,
    last_success_at DATETIME(6),
    last_error VARCHAR(1000),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_source_feed_url UNIQUE (feed_url),
    CONSTRAINT fk_source_category FOREIGN KEY (category_id) REFERENCES category (id),
    INDEX idx_source_next_fetch_at (next_fetch_at)
);

CREATE TABLE item (
    id BIGINT NOT NULL AUTO_INCREMENT,
    source_id BIGINT NOT NULL,
    guid VARCHAR(2048) NOT NULL,
    guid_hash CHAR(64) NOT NULL,
    link VARCHAR(2048) NOT NULL,
    link_hash CHAR(64) NOT NULL,
    title VARCHAR(500) NOT NULL,
    summary VARCHAR(500),
    author VARCHAR(255),
    published_at DATETIME(6),
    collected_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_item_source_guid_hash UNIQUE (source_id, guid_hash),
    CONSTRAINT uk_item_link_hash UNIQUE (link_hash),
    CONSTRAINT fk_item_source FOREIGN KEY (source_id) REFERENCES source (id)
);

CREATE TABLE tag (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(100) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_tag_name UNIQUE (name)
);

CREATE TABLE item_tag (
    item_id BIGINT NOT NULL,
    tag_id BIGINT NOT NULL,
    PRIMARY KEY (item_id, tag_id),
    CONSTRAINT fk_item_tag_item FOREIGN KEY (item_id) REFERENCES item (id),
    CONSTRAINT fk_item_tag_tag FOREIGN KEY (tag_id) REFERENCES tag (id)
);

CREATE TABLE tag_rule (
    id BIGINT NOT NULL AUTO_INCREMENT,
    keyword VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci NOT NULL,
    tag_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_tag_rule_keyword_tag UNIQUE (keyword, tag_id),
    CONSTRAINT fk_tag_rule_tag FOREIGN KEY (tag_id) REFERENCES tag (id)
);
