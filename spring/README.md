# payment en Spring Boot

La misma función que la versión en Python (`../app`), en Java 21 y Spring Boot 3.5. Usa las mismas variables de
entorno, la misma base `cinema_payments`, el mismo grupo de Kafka y las mismas rutas. Pasa las mismas pruebas
(`../contract`).

**La versión activa sigue siendo la de Python** hasta que se decida el cambio.

```bash
docker build -t payment-service-cinema:spring spring
cd contract && PAYMENT_IMAGE=payment-service-cinema:spring pytest
```

## Cambiar de versión y volver atrás

En local, con `infra-cinema/docker-compose.payment-spring.yml`. Reglas:

1. Nunca las dos a la vez: se detiene una y luego arranca la otra.
2. La base debe tener la migración `0002_outbox`, y la versión en Python, el código que la conoce. Si no, Python no arranca.
3. Para volver, se hace lo mismo al revés. `contract/test_relevo.py` lo comprueba en ambos sentidos.

## Diferencias

- Las métricas de `/metrics` tienen los nombres de Spring (`http_server_requests_seconds`): los paneles de Grafana
  que usan los de Python hay que ajustarlos.
- `/health` añade `"runtime": "spring"`, para saber cuál está respondiendo.

| Clase | Qué hace |
|---|---|
| `PaymentRules` | Reglas de pagos, sin framework |
| `PaymentService` | Casos de uso: cobrar, aplicar resultados, reembolsar |
| `Outbox` | Guarda los eventos con el pago y los publica con reintentos |
| `PaymentInitiatedListener` | Recibe `payment.initiated` |
| `WompiGateway` | Enlace de pago, consultas y firma de eventos |
| `PaymentController`, `Auth` | Rutas HTTP y permisos |
