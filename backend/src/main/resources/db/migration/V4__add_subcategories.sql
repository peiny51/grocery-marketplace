ALTER TABLE categories
    ADD COLUMN parent_id BIGINT REFERENCES categories (id) ON DELETE RESTRICT,
    DROP COLUMN attribute_template;

CREATE INDEX categories_parent_id_idx ON categories (parent_id);
