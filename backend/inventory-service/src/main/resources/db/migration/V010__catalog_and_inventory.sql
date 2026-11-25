CREATE TABLE products (
    id UUID PRIMARY KEY,
    sku VARCHAR(60) NOT NULL UNIQUE,
    name VARCHAR(160) NOT NULL,
    description VARCHAR(1000) NOT NULL,
    unit_price_cents BIGINT NOT NULL CHECK (unit_price_cents > 0),
    available BIGINT NOT NULL CHECK (available >= 0),
    active BOOLEAN NOT NULL
);

CREATE INDEX products_active_name_idx ON products (name, id) WHERE active;

CREATE TABLE inventory_reservations (
    order_id UUID PRIMARY KEY,
    status VARCHAR(16) NOT NULL CHECK (status IN ('RESERVED', 'REJECTED', 'RELEASED'))
);

CREATE TABLE inventory_reservation_items (
    order_id UUID NOT NULL REFERENCES inventory_reservations(order_id),
    product_id UUID NOT NULL REFERENCES products(id),
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (order_id, product_id)
);
