ALTER TABLE products
    ADD COLUMN category VARCHAR(24) NOT NULL DEFAULT 'OTHER'
        CHECK (category IN ('DESK', 'TECH', 'STATIONERY', 'LIGHTING', 'OTHER')),
    ADD COLUMN image_key VARCHAR(24) NOT NULL DEFAULT 'NONE'
        CHECK (image_key IN ('KEYBOARD', 'MAT', 'MOUSE', 'NOTEBOOK', 'STAND', 'LAMP', 'NONE'));

CREATE INDEX products_active_category_name_idx ON products (category, name, id) WHERE active;
