CREATE TABLE notifications (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    order_id UUID NOT NULL UNIQUE,
    type VARCHAR(24) NOT NULL CHECK (type IN ('ORDER_CONFIRMED', 'ORDER_CANCELLED')),
    message VARCHAR(200) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    read_at TIMESTAMPTZ
);

CREATE INDEX notifications_inbox_idx ON notifications (user_id, created_at DESC, id DESC);
