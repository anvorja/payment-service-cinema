-- El mismo esquema que crean las migraciones de Alembic (0001 y 0002). Solo actúa en una base nueva.
CREATE TABLE IF NOT EXISTS payments (
    id uuid PRIMARY KEY,
    reference varchar(80) NOT NULL CONSTRAINT uq_payments_reference UNIQUE,
    kind varchar(20) NOT NULL CONSTRAINT ck_payments_kind CHECK (kind IN ('tickets', 'recharge')),
    order_id integer,
    user_id integer,
    user_email varchar(255) NOT NULL,
    description varchar(255) NOT NULL,
    amount_in_cents integer NOT NULL CONSTRAINT ck_payments_amount CHECK (amount_in_cents > 0),
    currency varchar(3) NOT NULL,
    status varchar(20) NOT NULL CONSTRAINT ck_payments_status
        CHECK (status IN ('pending', 'approved', 'declined', 'voided', 'error')),
    transaction_id varchar(64) CONSTRAINT uq_payments_transaction_id UNIQUE,
    payment_method_type varchar(40),
    last_four varchar(4),
    expires_at timestamptz NOT NULL,
    order_context json,
    refund_status varchar(20) CONSTRAINT ck_payments_refund_status
        CHECK (refund_status IS NULL OR refund_status IN ('voided', 'manual_required')),
    refund_detail varchar(255),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_payments_user_email ON payments (user_email);
CREATE UNIQUE INDEX IF NOT EXISTS ux_payments_order_id ON payments (order_id) WHERE order_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_payments_pending ON payments (status, expires_at) WHERE status = 'pending';

CREATE TABLE IF NOT EXISTS payment_outbox (
    id bigserial PRIMARY KEY,
    topic varchar(120) NOT NULL,
    payload json NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz
);
-- La traza de quien generó el evento (traceparent): sale como encabezado de Kafka y el consumidor la continúa.
ALTER TABLE payment_outbox ADD COLUMN IF NOT EXISTS trace_context json;
CREATE INDEX IF NOT EXISTS ix_payment_outbox_pending ON payment_outbox (id) WHERE published_at IS NULL;

-- Deja la marca de Alembic para poder volver a la versión en Python sobre esta misma base.
CREATE TABLE IF NOT EXISTS alembic_version (
    version_num varchar(32) NOT NULL CONSTRAINT alembic_version_pkc PRIMARY KEY
);
DELETE FROM alembic_version WHERE version_num = '0001_payments';
INSERT INTO alembic_version SELECT '0002_outbox' WHERE NOT EXISTS (SELECT 1 FROM alembic_version);
