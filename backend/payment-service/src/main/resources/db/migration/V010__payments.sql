CREATE TABLE payments (
    order_id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    amount_cents BIGINT NOT NULL CHECK (amount_cents > 0),
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('SUCCEEDED', 'FAILED')),
    created_at TIMESTAMPTZ NOT NULL
);
