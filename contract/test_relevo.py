"""Cambio de versión (§4.1, paso 3): de Python a Java y de vuelta, sobre la misma base y el mismo grupo de Kafka."""
import os
import subprocess

import pytest
from harness import HERE, compose, healthy, initiated, new_order, payments, until, webhook

PYTHON, JAVA = "payment-service-cinema:contract", "payment-service-cinema:spring"


def switch(image: str, between=lambda: None) -> None:
    """Primero se detiene uno y luego arranca el otro: nunca los dos a la vez."""
    compose("stop", "payment")
    # Al recrear el contenedor se pierden sus registros: se guardan antes.
    with open(HERE / "relevo.log", "a") as log:
        log.write(compose("logs", "--no-color", "payment", check=False))
    between()
    os.environ["PAYMENT_IMAGE"] = image
    compose("up", "-d", "--no-deps", "payment")
    until(healthy, 90, f"{image} sano")


@pytest.fixture
def versions(bus):
    for image in (PYTHON, JAVA):
        if subprocess.run(["docker", "image", "inspect", image], capture_output=True).returncode:
            pytest.skip(f"Falta la imagen {image}")
    original = os.environ.get("PAYMENT_IMAGE", PYTHON)
    yield
    switch(original)


@pytest.mark.parametrize("old, new", [(PYTHON, JAVA), (JAVA, PYTHON)], ids=["python-a-java", "java-a-python"])
def test_el_relevo_no_pierde_compras(bus, wompi, versions, old, new):
    switch(old)
    started = new_order()  # su cobro lo crea la versión vieja y lo cierra la nueva
    bus.send("payment.initiated", initiated(started))
    until(lambda: payments(started), 40, "cobro creado por la versión vieja")

    orphan = new_order()  # llega cuando no hay ninguna encendida
    switch(new, between=lambda: bus.send("payment.initiated", initiated(orphan)))
    for order in (started, orphan):
        [payment] = until(lambda: payments(order), 60, "cobro disponible en la versión nueva")
        webhook(wompi.event(wompi.transaction(payment)))
        bus.wait("payment.success", order, 30)
        assert len(bus.events("payment.success", order)) == 1
