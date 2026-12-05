"""Contrato de payment por Kafka (K1–K8 de PLAN_MICROSERVICES.md §4.1)."""
import time
from concurrent.futures import ThreadPoolExecutor

import httpx
from harness import PAYMENT, bearer, compose, healthy, initiated, new_order, payments, until, webhook


def test_k1_crea_un_cobro_con_el_monto_y_vencimiento_del_evento(bus):
    order = new_order()
    event = initiated(order, amount=194800.0)
    bus.send("payment.initiated", event)
    [p] = until(lambda: payments(order), 15, "cobro creado")
    assert (p["amount_in_cents"], p["currency"], p["status"], p["kind"]) == (19480000, "COP", "pending", "tickets")
    assert p["expires_at"].isoformat()[:16] == p["expires_at"].fromisoformat(event["expires_at"]).astimezone(
        p["expires_at"].tzinfo).isoformat()[:16]
    assert p["user_email"] == "ana@example.com"


def test_k2_repetido_no_crea_otro_cobro(bus, pending):
    for _ in range(3):
        bus.send("payment.initiated", initiated(pending["order_id"]))
    order = new_order()  # cuando este se procesa, los repetidos ya pasaron
    bus.send("payment.initiated", initiated(order))
    until(lambda: payments(order), 15, "cobro posterior")
    assert [p["reference"] for p in payments(pending["order_id"])] == [pending["reference"]]


def test_k3_flujo_no_soportado_publica_payment_failed(bus):
    order = new_order()
    bus.send("payment.initiated", initiated(order, flow="card"))
    assert bus.wait("payment.failed", order)["failure_reason"]
    assert payments(order) == []


def test_k4_aprobado_publica_payment_success_con_todo_el_contexto(bus, wompi, pending):
    tx = wompi.transaction(pending)
    assert webhook(wompi.event(tx)).status_code == 200
    event = bus.wait("payment.success", pending["order_id"])
    context = initiated(pending["order_id"])["order_context"]
    assert {k: event[k] for k in context} == context
    assert event["transaction_id"] == tx["id"]
    assert event["payment_reference"] == pending["reference"]
    assert (event["payment_method_type"], event["payment_last_four"]) == ("CARD", "4242")
    assert bus.keys_of("payment.success", pending["order_id"]) == [str(pending["order_id"]).encode()]  # orden por compra


def test_k5_varias_confirmaciones_a_la_vez_publican_un_solo_evento(bus, wompi, pending):
    tx = wompi.transaction(pending)
    verify = lambda: httpx.post(f"{PAYMENT}/api/v1/payments/verify", json={"transaction_id": tx["id"]},  # noqa: E731
                                headers=bearer(), timeout=30)
    with ThreadPoolExecutor(10) as pool:
        calls = [pool.submit(webhook, wompi.event(tx)) for _ in range(5)] + [pool.submit(verify) for _ in range(5)]
        assert {c.result().status_code for c in calls} == {200}
    bus.wait("payment.success", pending["order_id"])
    time.sleep(12)  # da tiempo a que pase también el reconciliador (cada 10 s)
    assert len(bus.events("payment.success", pending["order_id"])) == 1


def test_k5_el_webhook_llega_mientras_el_reconciliador_consulta(bus, wompi, pending):
    tx = wompi.transaction(pending)
    wompi.during_lookup[pending["reference"]] = lambda: webhook(wompi.event(tx))
    bus.wait("payment.success", pending["order_id"], 30)
    time.sleep(4)
    assert len(bus.events("payment.success", pending["order_id"])) == 1


def test_k6_rechazado_publica_payment_failed(bus, wompi, pending):
    webhook(wompi.event(wompi.transaction(pending, status="DECLINED")))
    event = bus.wait("payment.failed", pending["order_id"])
    assert event["failure_reason"] == "Wompi rechazó el pago."
    assert bus.events("payment.success", pending["order_id"]) == []


def test_k6_monto_distinto_no_entrega_boletas(bus, wompi, pending):
    webhook(wompi.event(wompi.transaction(pending, amount_in_cents=100)))
    bus.wait("payment.failed", pending["order_id"])
    assert payments(pending["order_id"])[0]["status"] == "error"
    assert bus.events("payment.success", pending["order_id"]) == []


def _keeps_consuming(bus):
    order = new_order()
    bus.send("payment.initiated", initiated(order))
    until(lambda: payments(order), 40, "payment sigue consumiendo tras el mensaje roto")


def test_k7_mensaje_incompleto_va_a_la_cola_de_errores(bus):
    broken = {"flow": "wompi", "order_context": {"prueba": "k7"}}
    bus.send("payment.initiated", broken)
    until(lambda: [p for t, p in bus.seen if t == "payment.initiated.dlq" and p["original_payload"] == broken],
          20, "mensaje en payment.initiated.dlq")
    _keeps_consuming(bus)


def test_k7_evento_que_no_cumple_su_schema_se_aparta_sin_cobrar(bus):
    order = new_order()
    free = {**initiated(order), "amount": 0}
    bus.send("payment.initiated", free)
    [aside] = until(lambda: [p for t, p in bus.seen if t == "payment.initiated.dlq" and p["original_payload"] == free],
                    20, "mensaje en payment.initiated.dlq")
    assert "amount" in aside["error"]
    assert payments(order) == []


def test_k7_mensaje_que_no_es_json_no_atasca_el_consumidor(bus):
    bus.send("payment.initiated", b"esto no es json")
    _keeps_consuming(bus)


def test_k8_kafka_caido_al_aprobar_no_pierde_el_evento(bus, wompi, pending):
    compose("stop", "kafka")
    try:
        assert webhook(wompi.event(wompi.transaction(pending))).status_code == 200
        until(lambda: payments(pending["order_id"])[0]["status"] == "approved", 10, "pago aprobado")
        time.sleep(5)
    finally:
        compose("up", "-d", "--wait", "kafka")
    bus.wait("payment.success", pending["order_id"], timeout=90)


def test_k8_arrancar_sin_kafka_no_pierde_el_evento(bus, wompi, pending):
    compose("stop", "payment", "kafka")
    try:
        compose("up", "-d", "--no-deps", "payment")
        until(healthy, 120, "payment sano sin Kafka")
        assert webhook(wompi.event(wompi.transaction(pending))).status_code == 200
    finally:
        compose("up", "-d", "--wait", "kafka")
    bus.wait("payment.success", pending["order_id"], timeout=90)
    _keeps_consuming(bus)


def test_k10_lo_que_payment_publica_sigue_la_traza_que_lo_causo(bus, wompi, pending):
    """Un evento que llega con su traza la continúa en lo que publica; una petición HTTP (el webhook), también."""
    rechazo, aprobacion = "4bf92f3577b34da6a3ce929d0e0e4736", "0af7651916cd43dd8448eb211c80319c"
    order = new_order()
    bus.send("payment.initiated", initiated(order, flow="card"), {"traceparent": f"00-{rechazo}-00f067aa0ba902b7-01"})
    bus.wait("payment.failed", order)
    assert rechazo in bus.headers_of("payment.failed", order)[0]["traceparent"]

    response = webhook(wompi.event(wompi.transaction(pending)),
                       headers={"traceparent": f"00-{aprobacion}-b7ad6b7169203331-01"})
    assert response.headers["X-Request-Id"] == aprobacion
    bus.wait("payment.success", pending["order_id"])
    assert aprobacion in bus.headers_of("payment.success", pending["order_id"])[0]["traceparent"]

