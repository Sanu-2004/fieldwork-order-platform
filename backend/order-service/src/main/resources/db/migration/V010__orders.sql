CREATE TABLE customer_orders (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    request_key UUID NOT NULL,
    total_cents BIGINT NOT NULL CHECK (total_cents > 0),
    status VARCHAR(24) NOT NULL CHECK (status IN ('PENDING_INVENTORY', 'AWAITING_PAYMENT', 'CONFIRMED', 'CANCELLED')),
    reason VARCHAR(40),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE (user_id, request_key)
);

CREATE INDEX customer_orders_history_idx ON customer_orders (user_id, created_at DESC, id DESC);

CREATE TABLE order_items (
    order_id UUID NOT NULL REFERENCES customer_orders(id),
    line_number INTEGER NOT NULL,
    product_id UUID NOT NULL,
    name VARCHAR(160) NOT NULL,
    unit_price_cents BIGINT NOT NULL CHECK (unit_price_cents > 0),
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (order_id, line_number)
);
