"""K9: la compra completa, con booking e inventory reales y Wompi simulado."""
import os
import subprocess

import httpx
import psycopg
import pytest
from harness import BOOKING, bearer, compose, healthy, payments, until, webhook

IMAGES = [os.getenv("BOOKING_IMAGE", "booking-service-cinema:contract"),
          os.getenv("INVENTORY_IMAGE", "inventory-service-cinema:contract")]


@pytest.fixture(scope="module")
def booking(bus):
    for image in IMAGES:
        if subprocess.run(["docker", "image", "inspect", image], capture_output=True).returncode:
            pytest.skip(f"Falta la imagen {image} (ver contract/README.md)")
    with psycopg.connect("postgresql://ci:ci@localhost:35432/postgres", autocommit=True) as db:
        db.execute("CREATE DATABASE cinema_booking")
    compose("--profile", "saga", "up", "-d", "booking", "inventory")
    until(lambda: healthy(BOOKING), 90, "booking sano")
    bus.send("user.registered", {"id": 7, "email": "ana@example.com", "first_name": "Ana", "last_name": "Ñáñez",
                                 "phone": "3000000000", "role": "customer"})
    bus.send("movie.created", {"movie_id": 2, "title": "Los Domingos", "genre": "Familia", "duration": 150,
                               "rating": "PG-13", "price": 20000.0, "available_tickets": 50, "max_capacity": 100})

    def synced():
        with psycopg.connect("postgresql://ci:ci@localhost:35432/cinema_booking") as db:
            return db.execute("SELECT (SELECT count(*) FROM users) * (SELECT count(*) FROM movies)").fetchone()[0]

    until(synced, 40, "usuario y película en booking")

    def inventory_listening():
        out = compose("exec", "-T", "kafka", "/opt/kafka/bin/kafka-consumer-groups.sh", "--bootstrap-server",
                      "localhost:9092", "--describe", "--group", "inventory-contract", "--state", check=False)
        return "Stable" in out

    until(inventory_listening, 60, "inventory escuchando", every=1)


def buy() -> int:
    res = httpx.post(f"{BOOKING}/api/v1/purchases", json={"movie_id": 2, "quantity": 2}, headers=bearer(), timeout=30)
    assert res.status_code == 201, res.text
    return res.json()["id"]


def status(order: int) -> str:
    return httpx.get(f"{BOOKING}/api/v1/purchases/{order}", headers=bearer(), timeout=10).json()["status"]


def test_k9_compra_pagada_queda_confirmada(bus, wompi, booking):
    order = buy()
    [payment] = until(lambda: payments(order), 40, "cobro creado por la saga")
    assert payment["amount_in_cents"] == 4_000_000
    webhook(wompi.event(wompi.transaction(payment)))
    assert len(bus.wait("purchase.confirmed", order, 30)["tickets"]) == 2
    assert status(order) == "confirmed"


def test_k9_pago_rechazado_cancela_y_libera_el_cupo(bus, wompi, booking):
    order = buy()
    [payment] = until(lambda: payments(order), 40, "cobro creado por la saga")
    webhook(wompi.event(wompi.transaction(payment, status="DECLINED")))
    assert bus.wait("inventory.release", order, 30)["quantity"] == 2
    until(lambda: status(order) == "cancelled", 10, "compra cancelada")
