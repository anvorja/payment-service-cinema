import pytest
from harness import Bus, FakeWompi, compose, healthy, initiated, new_order, payments, until


@pytest.fixture(scope="session")
def wompi():
    return FakeWompi()


@pytest.fixture(scope="session")
def bus(wompi):
    compose("--profile", "saga", "down", "-v", "--remove-orphans")
    try:
        compose("up", "-d", "--wait", "kafka", "postgres", "redis")
        bus = Bus()
        compose("up", "-d", "payment")
        until(healthy, 90, "payment sano")

        # El consumidor lee desde "latest": se insiste hasta que esté escuchando.
        order = new_order()

        def listening():
            bus.send("payment.initiated", initiated(order))
            return payments(order)

        until(listening, 60, "payment consumiendo payment.initiated", every=1)
        yield bus
        bus.alive = False
    finally:
        logs = compose("--profile", "saga", "logs", "--no-color", "payment", "booking", "inventory", check=False)
        (__import__("pathlib").Path(__file__).parent / "ultima-ejecucion.log").write_text(logs)
        compose("--profile", "saga", "down", "-v", check=False)


@pytest.fixture
def pending(bus):
    """Una compra con su cobro creado y sin pagar."""
    order = new_order()
    bus.send("payment.initiated", initiated(order))
    return until(lambda: payments(order), 15, "cobro creado")[0]
