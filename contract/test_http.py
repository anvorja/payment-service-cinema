"""Contrato HTTP de payment: lo que usan cinema_ui, booking y Wompi."""
from urllib.parse import parse_qs, urlparse

import httpx
import pytest
from harness import INTERNAL_TOKEN, PAYMENT, bearer, check_schema, payments, webhook  # noqa: F401

API = f"{PAYMENT}/api/v1/payments"
VIEW = {"id", "reference", "kind", "order_id", "description", "amount", "currency", "status", "transaction_id",
        "payment_method_type", "last_four", "refund_status", "expires_at", "created_at"}


def get(path, **kw):
    return httpx.get(f"{API}{path}", timeout=20, **kw)


def refund(order, token=INTERNAL_TOKEN):
    return httpx.post(f"{PAYMENT}/internal/refunds", json={"order_id": order}, headers={"X-Internal-Token": token}, timeout=20)


def test_cobro_con_enlace_firmado(pending):
    body = get(f"/orders/{pending['order_id']}", headers=bearer()).json()
    assert set(body) == VIEW | {"checkout_url"}
    assert (body["status"], body["amount"], body["kind"]) == ("pending", 20000.0, "tickets")
    assert body["description"] == "1 boleta · Los Domingos"
    query = {k: v[0] for k, v in parse_qs(urlparse(body["checkout_url"]).query).items()}
    assert set(query) == {"public-key", "currency", "amount-in-cents", "reference", "signature:integrity",
                          "expiration-time", "redirect-url", "customer-data:email"}
    import hashlib
    raw = f"{body['reference']}2000000COP{query['expiration-time']}test_integrity_ci"
    assert query["signature:integrity"] == hashlib.sha256(raw.encode()).hexdigest()


def test_el_cobro_es_privado(pending):
    path = f"/orders/{pending['order_id']}"
    assert get(path, headers=bearer("otra@example.com")).status_code == 404
    assert get(path).status_code in (401, 403)
    assert get(path, headers={"Authorization": "Bearer falso"}).status_code == 401


def test_webhook_con_firma_falsa_se_rechaza(wompi, pending):
    assert webhook(wompi.event(wompi.transaction(pending, visible=False), secret="otro")).status_code == 401
    assert payments(pending["order_id"])[0]["status"] == "pending"


def test_webhook_de_otra_app_del_comercio_se_ignora(wompi, bus):
    tx = wompi.transaction({"reference": "api-drinks-123456789012", "amount_in_cents": 100}, visible=False)
    res = webhook(wompi.event(tx))
    assert (res.status_code, res.json()) == (200, {"received": True})


def test_verificar_una_transaccion(wompi, pending):
    def verify(tx, email="ana@example.com"):
        return httpx.post(f"{API}/verify", json={"transaction_id": tx}, headers=bearer(email), timeout=20)

    tx = wompi.transaction(pending)
    assert verify("no-existe").status_code == 404
    assert verify(tx["id"], "otra@example.com").status_code == 404
    res = verify(tx["id"])
    assert res.json()["status"] == "approved" and set(res.json()) == VIEW


def test_recarga(bus, wompi):
    def recharge(amount):
        return httpx.post(f"{API}/recharges", json={"amount": amount}, headers=bearer("rec@example.com"), timeout=20)

    assert recharge(500).status_code == 422
    res = recharge(50_000)
    assert res.status_code == 201 and res.json()["checkout_url"]
    webhook(wompi.event(wompi.transaction({"reference": res.json()["reference"], "amount_in_cents": 5_000_000})))
    [mine] = get("/me", headers=bearer("rec@example.com")).json()
    assert (mine["kind"], mine["status"], mine["order_id"]) == ("recharge", "approved", None)


@pytest.mark.parametrize("method, expected, voids", [("CARD", "voided", 1), ("NEQUI", "manual_required", 0)])
def test_reembolso(wompi, pending, method, expected, voids):
    tx = wompi.transaction(pending, method=method)
    webhook(wompi.event(tx))
    for _ in range(2):  # repetirlo no devuelve el dinero dos veces
        body = refund(pending["order_id"]).json()
        assert set(body) == {"reference", "refund_status", "detail"} and body["refund_status"] == expected
    assert wompi.voided.count(tx["id"]) == voids


def test_reembolso_anulado_cuya_respuesta_se_pierde(wompi, pending):
    """Wompi anula pero su respuesta no llega: el siguiente intento ve que ya está anulada y no pide devolverla a mano
    (devolverla desde el panel la devolvería dos veces)."""
    tx = wompi.transaction(pending)
    webhook(wompi.event(tx))
    wompi.lose_next_void = True
    assert refund(pending["order_id"]).status_code == 503  # resultado desconocido: se deja para otro intento
    body = refund(pending["order_id"]).json()
    assert body["refund_status"] == "voided", body
    assert wompi.voided.count(tx["id"]) == 2 and wompi.transactions[tx["id"]]["status"] == "VOIDED"


def test_reembolso_sin_cobro_y_sin_permiso(pending):
    assert refund(pending["order_id"]).json()["refund_status"] is None
    assert refund(pending["order_id"], "falso").status_code == 401


def test_solo_valen_los_tokens_que_firma_auth(pending):
    """Con la clave pública del JWKS no se puede firmar uno que pase, ni sirven uno de otra clave, de otro emisor,
    sin tipo o de refresco."""
    import time

    import jwt
    from cryptography.hazmat.primitives.asymmetric import rsa
    from harness import JWT_KEY

    def firmado(clave=JWT_KEY, **cambios):
        claims = {"sub": "ana@example.com", "type": "access", "iss": "cinemaplus-auth", "exp": int(time.time()) + 600}
        claims = {k: v for k, v in {**claims, **cambios}.items() if v is not None}
        return {"Authorization": f"Bearer {jwt.encode(claims, clave, algorithm='RS256', headers={'kid': 'contrato'})}"}

    otra = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    url = f"{PAYMENT}/api/v1/payments/me"
    assert httpx.get(url, headers=firmado(), timeout=10).status_code != 401
    for headers in (firmado(clave=otra), firmado(iss="otro"), firmado(type=None), firmado(type="refresh"),
                    firmado(exp=None)):
        assert httpx.get(url, headers=headers, timeout=10).status_code == 401
