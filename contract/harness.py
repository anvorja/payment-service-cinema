"""Herramientas de las pruebas de contrato: Docker, Kafka, Postgres y un Wompi simulado."""
import hashlib
import itertools
import json
import os
import subprocess
import threading
import time
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

import httpx
import jwt
import psycopg
from confluent_kafka import Consumer, Producer, TopicPartition
from confluent_kafka.admin import AdminClient, NewTopic
from cryptography.hazmat.primitives.asymmetric import rsa
from jsonschema import Draft7Validator

HERE = Path(__file__).parent
KAFKA = "localhost:39092"
PAYMENT = "http://localhost:38003"
BOOKING = "http://localhost:38004"
# Hace de auth-service: firma los tokens con una clave RSA nueva en cada corrida y publica la pública en su JWKS.
JWT_KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)
JWKS = {"keys": [{**json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(JWT_KEY.public_key())),
                  "kid": "contrato", "alg": "RS256", "use": "sig"}]}
EVENTS_SECRET = "test_events_ci"
INTERNAL_TOKEN = "interno-falso"
TOPICS = [
    "payment.initiated", "payment.success", "payment.failed", "payment.initiated.dlq",
    "order.created", "order.refunded", "inventory.reserved", "inventory.insufficient", "inventory.release",
    "purchase.confirmed", "ticket.validated", "user.registered", "user.deactivated",
    "movie.created", "movie.updated", "movie.deactivated",
]


def compose(*args: str, check: bool = True) -> str:
    cmd = ["docker", "compose", "-f", str(HERE / "docker-compose.yml"), *args]
    run = subprocess.run(cmd, capture_output=True, text=True, env=os.environ)
    if check and run.returncode:
        raise RuntimeError(f"{' '.join(args)}: {run.stderr[-1500:]}")
    return run.stdout


def until(check, timeout: float, what: str, every: float = 0.3):
    """Espera a que check() devuelva algo verdadero."""
    end = time.time() + timeout
    while time.time() < end:
        value = check()
        if value:
            return value
        time.sleep(every)
    raise AssertionError(f"No ocurrió en {timeout:.0f}s: {what}")


# ── Wompi (y las consultas a catalog de K9) ───────────────────────────────────

class FakeWompi:
    def __init__(self):
        self.transactions: dict[str, dict] = {}
        self.voided: list[str] = []
        # Lo que pasa mientras payment consulta una referencia: {referencia: función}.
        self.during_lookup: dict = {}
        # La próxima anulación se hace, pero la respuesta no llega (se corta la conexión).
        self.lose_next_void = False
        fake = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def reply(self, code, body):
                raw = json.dumps(body).encode()
                self.send_response(code)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)

            def do_GET(self):
                url = urlparse(self.path)
                if url.path == "/api/v1/auth/jwks.json":
                    return self.reply(200, JWKS)
                if url.path.startswith("/api/v1/movies/"):
                    return self.reply(200, {"id": int(url.path.split("/")[4]), "available_tickets": 50})
                if url.path.startswith("/api/"):
                    return self.reply(200, [])
                if self.headers.get("Authorization") != "Bearer prv_test_ci":
                    return self.reply(404, {})
                if url.path == "/v1/transactions":
                    ref = parse_qs(url.query)["reference"][0]
                    fake.during_lookup.pop(ref, lambda: None)()
                    return self.reply(200, {"data": [t for t in fake.transactions.values() if t["reference"] == ref]})
                found = fake.transactions.get(url.path.rsplit("/", 1)[-1])
                return self.reply(200, {"data": found}) if found else self.reply(404, {})

            def do_POST(self):
                tx = self.path.split("/")[-2]
                fake.voided.append(tx)
                found = fake.transactions.get(tx)
                if found and found["status"] == "VOIDED":  # como Wompi: una transacción anulada no se anula otra vez
                    return self.reply(422, {"error": {"type": "INPUT_VALIDATION_ERROR",
                                                      "reason": "La transacción ya está anulada"}})
                if found:
                    found["status"] = "VOIDED"
                if fake.lose_next_void:
                    fake.lose_next_void = False
                    self.close_connection = True
                    return
                self.reply(201, {"data": {"status": "VOIDED"}})

        self.server = ThreadingHTTPServer(("0.0.0.0", 38080), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def transaction(self, payment: dict, status="APPROVED", method="CARD", visible=True, **changes) -> dict:
        tx = {
            "id": f"tx-{payment['reference'][-12:]}",
            "reference": payment["reference"],
            "status": status,
            "amount_in_cents": payment["amount_in_cents"],
            "currency": "COP",
            "payment_method_type": method,
            "payment_method": {"extra": {"last_four": "4242"}} if method == "CARD" else {},
            "created_at": "2026-12-03T12:00:00.000Z",
            **changes,
        }
        if visible:
            self.transactions[tx["id"]] = tx
        return tx

    @staticmethod
    def event(tx: dict, secret: str = EVENTS_SECRET) -> dict:
        ts = int(time.time())
        raw = f"{tx['id']}{tx['status']}{tx['amount_in_cents']}{ts}{secret}"
        return {
            "event": "transaction.updated",
            "data": {"transaction": tx},
            "timestamp": ts,
            "signature": {
                "properties": ["transaction.id", "transaction.status", "transaction.amount_in_cents"],
                "checksum": hashlib.sha256(raw.encode()).hexdigest(),
            },
        }


# ── Kafka ─────────────────────────────────────────────────────────────────────

class Bus:
    """Publica mensajes y guarda todo lo que pasa por los topics."""

    def __init__(self):
        admin = AdminClient({"bootstrap.servers": KAFKA})
        for future in admin.create_topics([NewTopic(t, 1, 1) for t in TOPICS]).values():
            future.result(20)
        self.producer = Producer({"bootstrap.servers": KAFKA})
        self.seen: list[tuple[str, object]] = []
        self.keys: list[bytes | None] = []  # la clave de cada mensaje de seen, en el mismo orden
        self.headers: list[dict[str, str]] = []  # y sus encabezados
        self.consumer = Consumer({"bootstrap.servers": KAFKA, "group.id": "observador", "enable.auto.commit": False})
        self.consumer.assign([TopicPartition(t, 0, 0) for t in TOPICS])
        self.alive = True
        threading.Thread(target=self._listen, daemon=True).start()

    def _listen(self):
        while self.alive:
            msg = self.consumer.poll(0.2)
            if msg is None or msg.error():
                continue
            try:
                payload = json.loads(msg.value())
            except ValueError:
                payload = msg.value()
            self.keys.append(msg.key())
            self.headers.append({k: v.decode() for k, v in msg.headers() or []})
            self.seen.append((msg.topic(), payload))

    def send(self, topic: str, payload, headers: dict[str, str] | None = None) -> None:
        raw = payload if isinstance(payload, bytes) else json.dumps(payload).encode()
        self.producer.produce(topic, raw, headers=list((headers or {}).items()))
        assert self.producer.flush(20) == 0

    def events(self, topic: str, order_id: int) -> list[dict]:
        return [p for t, p in list(self.seen) if t == topic and isinstance(p, dict) and p.get("order_id") == order_id]

    def keys_of(self, topic: str, order_id: int) -> list[bytes | None]:
        return [k for (t, p), k in zip(list(self.seen), list(self.keys))
                if t == topic and isinstance(p, dict) and p.get("order_id") == order_id]

    def headers_of(self, topic: str, order_id: int) -> list[dict[str, str]]:
        return [h for (t, p), h in zip(list(self.seen), list(self.headers))
                if t == topic and isinstance(p, dict) and p.get("order_id") == order_id]

    def wait(self, topic: str, order_id: int, timeout: float = 20) -> dict:
        event = until(lambda: self.events(topic, order_id), timeout, f"{topic} de la orden {order_id}")[0]
        if (HERE / "schemas" / f"{topic}-value.json").exists():
            check_schema(topic, event)
        return event


def check_schema(topic: str, event: dict) -> None:
    schema = json.loads((HERE / "schemas" / f"{topic}-value.json").read_text())
    errors = [f"{'/'.join(map(str, e.path))}: {e.message}" for e in Draft7Validator(schema).iter_errors(event)]
    assert not errors, f"{topic} no cumple su esquema: {errors}"


# ── Payment visto desde fuera ─────────────────────────────────────────────────

_orders = itertools.count(1000)


def new_order() -> int:
    return next(_orders)


def initiated(order_id: int, amount: float = 20000.0, **changes) -> dict:
    event = {
        "flow": "wompi",
        "amount": amount,
        "expires_at": (datetime.now(timezone.utc) + timedelta(minutes=10)).isoformat(),
        "order_context": {
            "order_id": order_id, "user_id": 7, "user_email": "ana@example.com", "customer_name": "Ana Ñáñez",
            "movie_id": 2, "movie_title": "Los Domingos", "movie_genre": "Familia", "movie_duration": 150,
            "movie_rating": "PG-13", "quantity": 1, "total_amount": amount,
            "purchase_created_at": "2026-12-03T18:45:09.095726-05:00", "show_date": "2026-12-05",
            "show_time": "09:00", "showtime_id": 23223, "theater_name": "Chipichape",
            "theater_location": "Cali", "show_format": "2d_dubbed",
            "tickets": [{"code": f"CINE-{order_id}", "seat": "D6", "status": "ACTIVE"}],
        },
    }
    check_schema("payment.initiated", event)
    return {**event, **changes}


def payments(order_id: int) -> list[dict]:
    with psycopg.connect("postgresql://ci:ci@localhost:35432/cinema_payments") as db:
        cur = db.execute("SELECT * FROM payments WHERE order_id = %s", (order_id,))
        return [dict(zip([c.name for c in cur.description], row)) for row in cur.fetchall()]


def bearer(email: str = "ana@example.com") -> dict:
    claims = {"sub": email, "type": "access", "iss": "cinemaplus-auth", "exp": int(time.time()) + 600}
    return {"Authorization": f"Bearer {jwt.encode(claims, JWT_KEY, algorithm='RS256', headers={'kid': 'contrato'})}"}


def webhook(event: dict, timeout: float = 90, headers: dict[str, str] | None = None) -> httpx.Response:
    return httpx.post(f"{PAYMENT}/api/v1/payments/webhooks/wompi", json=event, timeout=timeout, headers=headers)


def healthy(url: str = PAYMENT) -> bool:
    try:
        return httpx.get(f"{url}/health", timeout=3).status_code == 200
    except httpx.HTTPError:
        return False
