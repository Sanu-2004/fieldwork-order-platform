ALTER TABLE products
    ADD COLUMN highlights JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN specifications JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD CHECK (jsonb_typeof(highlights) = 'array'),
    ADD CHECK (jsonb_typeof(specifications) = 'array');

CREATE INDEX products_in_stock_category_name_idx
    ON products (category, name, id) WHERE active AND available > 0;
