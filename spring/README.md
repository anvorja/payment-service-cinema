# payment en Spring Boot

La misma función que la versión en Python (`../app`), en Java 21 y Spring Boot 4.2, con arquitectura limpia
(scaffold de Bancolombia 5.5.1). Usa las mismas variables de entorno, base `cinema_payments`, grupo de Kafka y rutas.

**La versión activa sigue siendo la de Python** hasta que se decida el cambio.

| Módulo | Qué contiene |
|---|---|
| `domain/model` | Reglas de los pagos y los puertos (`gateways`). Java puro |
| `domain/usecase` | Un caso de uso por intención: cobrar, aplicar un resultado, reembolsar… |
| `infrastructure/driven-adapters` | Base de datos, eventos (outbox y Kafka) y Wompi |
| `infrastructure/entry-points` | API, consumidor de `payment.initiated` y reconciliación periódica |
| `applications/app-service` | Arranque y configuración |

```bash
./gradlew build                                   # pruebas, reglas de arquitectura y 90 % de cobertura del dominio
docker build -t payment-service-cinema:spring .   # imagen
cd ../contract && PAYMENT_IMAGE=payment-service-cinema:spring pytest   # contrato con los demás servicios
```

## Cambiar de versión y volver atrás

En local, con `infra-cinema/docker-compose.payment-spring.yml`. Reglas:

1. Nunca las dos a la vez: se detiene una y luego arranca la otra.
2. La base debe tener la migración `0002_outbox`.
3. Para volver, se hace lo mismo al revés. `contract/test_relevo.py` lo comprueba en ambos sentidos.

## Diferencias con la versión en Python

- Las métricas de `/metrics` tienen los nombres de Spring: los paneles de Grafana hay que ajustarlos.
- `/health` añade `"runtime": "spring"`. Los errores añaden un `code` estable, además de `detail`.
