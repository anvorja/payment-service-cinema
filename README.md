# payment-service-cinema

Cobra las boletas y las recargas de la tarjeta Cinema+ con el **Web Checkout de
Wompi** y guarda el historial de pagos. La persona paga en Wompi (tarjeta, PSE,
Nequi, Bancolombia…): sus datos de pago nunca pasan por nuestros servicios.

## Stack

Java 21 y Spring Boot 4.2, con arquitectura limpia (scaffold de Bancolombia), puerto **8003**. Base propia
**`cinema_payments`** (dueño único: este servicio).

**Hay otra versión en Python en la rama `python`**, con las mismas rutas, eventos y base. La que opera es esta.

| Módulo | Qué contiene |
|---|---|
| `domain/model` | Reglas de los pagos y los puertos (`gateways`). Java puro |
| `domain/usecase` | Un caso de uso por intención: cobrar, aplicar un resultado, reembolsar… |
| `infrastructure/driven-adapters` | Base de datos, eventos (outbox y Kafka) y Wompi |
| `infrastructure/entry-points` | API, consumidor de `payment.initiated` y reconciliación periódica |
| `applications/app-service` | Arranque y configuración |

## Flujo de una compra de boletas

```
1. booking-service (inventario ya reservado) ── payment.initiated {flow: wompi, amount, expires_at, order_context}
2. payment-service crea el cobro en cinema_payments: referencia cinemaplus-<uuid>, vence en expires_at
3. Frontend: GET /api/v1/payments/orders/{order_id} → checkout_url → redirige a Wompi
4. La persona paga en Wompi → Wompi redirige a <PAYMENTS_REDIRECT_URL>?id=<transacción>
5. El resultado llega por cualquiera de estas vías (la primera gana, las demás no cambian nada):
     • POST /api/v1/payments/verify  (el frontend al volver)
     • POST /api/v1/payments/webhooks/wompi  (evento transaction.updated firmado)
     • reconciliador: consulta en Wompi los pagos pendientes cada PAYMENTS_RECONCILE_INTERVAL_SECONDS
6. payment-service publica payment.success o payment.failed UNA vez → la saga de booking sigue igual
   (confirma, genera los tickets con QR, notification envía el correo)
```

- **`expires_at` lo fija booking-service**, porque es quien retiene los
  asientos mientras la persona paga (`PAYMENT_CHECKOUT_TTL_SECONDS`). Se
  firma como `expiration-time`: pasada esa hora Wompi no cobra el enlace.
- **Idempotencia:** un cobro por `order_id` (índice único). Los reintentos de
  `payment.initiated` reutilizan el mismo cobro y el mismo enlace. Un pago solo
  avanza una vez (bloqueo de fila + regla de dominio).
- **Monto:** si Wompi reporta un monto o moneda distintos, el pago queda en
  `error`: nunca se entregan boletas por menos de su precio.
- **Enlace vencido:** un pago `pending` sin transacción y ya vencido se ve como
  `expired` ("Sin completar": no se cobró nada). Se deriva al leer, no se
  guarda: un PSE que empezó a tiempo todavía puede resolverse.

## Recargas Cinema+

`POST /api/v1/payments/recharges {amount}` crea un cobro `kind=recharge`
(entre `RECHARGE_MIN_AMOUNT` y `RECHARGE_MAX_AMOUNT`, vence en
`RECHARGE_CHECKOUT_TTL_MINUTES`) y devuelve el `checkout_url`. Vuelve a la
misma página de resultado que las boletas.

## Reembolsos

`booking-service` cancela una compra y llama a `POST /internal/refunds
{order_id}` (con `X-Internal-Token`):

| Cómo se pagó | Qué pasa | `refund_status` |
|---|---|---|
| Tarjeta (`CARD`) | Wompi anula la transacción (`POST /transactions/{id}/void`, llave privada) | `voided` |
| Wompi rechaza la anulación, pero la transacción ya está anulada | Una anulación anterior se hizo y su respuesta se perdió: el dinero ya volvió | `voided` |
| Otro medio (PSE, Nequi…) o Wompi rechaza la anulación | Wompi no lo devuelve por API: queda marcado para devolverlo desde el panel de Wompi | `manual_required` |
| Nunca se cobró | Nada que devolver | `null` |

También se usa cuando llega un pago aprobado para una compra que ya se canceló
(pago tardío o doble venta del asiento).

## API HTTP

Públicas vía Traefik (`/api/v1/payments`), con el JWT de auth-service:

| Método | Ruta | Uso |
|---|---|---|
| `GET` | `/api/v1/payments/me` | Historial de pagos (boletas y recargas) |
| `GET` | `/api/v1/payments/orders/{order_id}` | Cobro de una compra, con `checkout_url` mientras se pueda pagar. `404` mientras booking no lo haya pedido |
| `POST` | `/api/v1/payments/recharges` | Inicia una recarga Cinema+ |
| `POST` | `/api/v1/payments/verify` | Consulta en Wompi la transacción con que volvió la persona y aplica el resultado |
| `POST` | `/api/v1/payments/webhooks/wompi` | Eventos de Wompi. Público: la confianza viene del checksum (`WOMPI_EVENTS_SECRET`) |

Internas (no pasan por Traefik; `X-Internal-Token`):

| Método | Ruta | Uso |
|---|---|---|
| `POST` | `/internal/refunds` | Devuelve el dinero de una compra cancelada |

`GET /health`, `GET /metrics` (Prometheus) y `/docs` (OpenAPI).

## Eventos Kafka

- **Consume** `payment.initiated` (`flow=wompi`). Un flujo viejo (`card`/`pse`)
  responde `payment.failed`. Un mensaje que falla va a `payment.initiated.dlq`.
- **Publica** `payment.success` / `payment.failed`, con `payment_reference` y
  `payment_method_type`. Ver `kafka-schemas-cinema`.

**Cada evento se valida antes de procesarlo** contra el schema de su topic (`EventContracts`). Si no lo cumple, va a
`<topic>.dlq` con el campo que falló, sin el valor recibido. Se ignoran los campos que el schema no conoce y no se
revisa el formato de los textos, igual que en los servicios en Python. Las copias de `infrastructure/entry-points/payment-consumer/src/main/resources/schemas` vienen de
`kafka-schemas-cinema`: se actualizan allá con `python copias.py`, no a mano aquí.

Un `payment.initiated` con un `flow` que no se soporta no va a la cola de errores: se responde con `payment.failed`
para que booking cancele la compra de una vez (K3).

`payment.success` y `payment.failed` llevan el `order_id` como clave: los de una misma compra caen en la misma
partición y llegan en orden.

## Variables de entorno

Todas en `.env.example`. Las esenciales:

| Variable | Para qué |
|---|---|
| `DATABASE_URL` | `cinema_payments` |
| `MIGRATE_ON_START` | `true`: aplica las migraciones al arrancar (cada una corre una sola vez) |
| `JWT_JWKS_URL` / `JWT_ISSUER` | Dónde auth-service publica la clave pública con que se validan los tokens (RS256) y el emisor que se exige |
| `INTERNAL_SERVICE_TOKEN` | El mismo de booking-service |
| `CORS_ORIGINS` | Orígenes del frontend, separados por coma |
| `WOMPI_PUBLIC_KEY`, `WOMPI_PRIVATE_KEY`, `WOMPI_INTEGRITY_SECRET`, `WOMPI_EVENTS_SECRET` | Llaves del comercio (Wompi → Desarrolladores). Sandbox: `pub_test_`, `prv_test_`, `test_integrity_`, `test_events_` |
| `WOMPI_API_URL` | `https://sandbox.wompi.co/v1` o `https://production.wompi.co/v1` |
| `PAYMENTS_REDIRECT_URL` | Página de resultado del frontend. Cambia según el ambiente: ver la tabla de abajo |
| `PAYMENTS_REFERENCE_PREFIX` | `cinemaplus` |

El servicio no arranca si falta una llave (falla con el nombre de la variable).
**La llave privada es obligatoria:** Wompi ya no responde la consulta de una
transacción sin ella (devuelve `404` aunque la transacción exista).

### A dónde vuelve Wompi después de pagar

`PAYMENTS_REDIRECT_URL` debe ser la dirección en la que la persona abrió la app. Wompi no acepta
`localhost`; en local se usa `lvh.me`, que apunta a tu propia máquina.

| Dónde corre la app | `PAYMENTS_REDIRECT_URL` |
|---|---|
| Desarrollo, todo en Docker | `http://lvh.me:8090/pago/resultado` |
| Desarrollo, `cinema_ui` con `pnpm dev` | `http://lvh.me:5173/pago/resultado` |
| Compartida por ngrok | `https://<dominio de ngrok>/pago/resultado` |
| **Producción** | `https://<dominio público de la web>/pago/resultado` |

Después de cambiarla hay que recrear el contenedor (`up -d --force-recreate --no-deps payment-service`):
reiniciarlo no vuelve a leer el `.env`.

En **producción** cambian también las llaves `WOMPI_*` (las de producción), `WOMPI_API_URL`
(`https://production.wompi.co/v1`), `CORS_ORIGINS` y la URL de eventos en el panel de Wompi.

## Base de datos

Con `MIGRATE_ON_START=true` crea lo que falte al arrancar. En una base que ya usó la versión en Python no cambia nada.

Hacia PostgreSQL hay límites por defecto (5 s para conectar, 15 s por consulta, 10 s para obtener una conexión del
pool); los que traiga `DATABASE_URL` ganan.

Los 401 y 403 llevan el mismo cuerpo de error que el resto (`code` y `detail`); si auth no entrega sus claves públicas
(caído al arrancar), la petición recibe 503, no 500. Errores con el mismo modelo que booking: una subclase de
`DomainException` por caso, con su `CODE`, y solo `ErrorHandler` decide el código HTTP.

## Trazas

Cada petición recibe un `trace_id` (OpenTelemetry, con `spring-boot-starter-opentelemetry`) que sigue por HTTP y por
Kafka en el encabezado W3C `traceparent`. Sale en cada línea de log y vuelve al cliente en `X-Request-Id`. A Wompi no
se le envía. Los eventos de la outbox guardan la traza de quien los generó (`trace_context`) y salen con ella; cada
mensaje que consume se procesa dentro de la traza de quien lo publicó. Con
`MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT` (lo pone `infra-cinema/docker-compose.monitoring.yml`) las
trazas se envían a Jaeger; sin ella, el id igual viaja. Código en el módulo `trace-context`.

## Correr en local

La app debe abrirse en `http://lvh.me:8090` (Docker) o `http://lvh.me:5173` (`pnpm dev`), no en `localhost`. Para que Wompi
también avise por webhook a tu máquina, ver `infra-cinema/DEVELOPMENT.md`,
"Pagos con Wompi en local". Sin webhook funciona igual: el resultado llega al
volver de Wompi o por el reconciliador.

```bash
./gradlew build          # pruebas, reglas de arquitectura y 90 % de cobertura del dominio (necesita Docker)
./gradlew bootRun        # con las variables de .env.example; normalmente se usa Docker (infra-cinema)
```

## Eventos que no se pierden (outbox)

El resultado de un pago y su evento se guardan en la misma transacción (tabla `payment_outbox`). Un proceso aparte
los publica en Kafka y reintenta hasta lograrlo. Un evento puede llegar repetido, pero no perderse: booking y
catalog ya ignoran los repetidos.

Las pruebas de `contract/` comprueban este flujo completo: ver [`contract/README.md`](contract/README.md). El
repositorio de pagos se prueba además contra un PostgreSQL real (Testcontainers): un solo cobro por compra, el
bloqueo de fila entre webhook y reconciliador, y qué pagos revisa el reconciliador.

## Pruebas en sandbox

Tarjetas de Wompi: `4242 4242 4242 4242` aprobada, `4111 1111 1111 1111`
rechazada (cualquier CVC y fecha futura). Nequi y PSE tienen sus datos de
prueba en la documentación de Wompi ("Datos de prueba en Sandbox").

## Mismo comercio que api-drinks

Este servicio usa el mismo comercio sandbox de Wompi que api-drinks. Wompi
admite **una sola URL de eventos por comercio**: mientras apunte a cine, los
eventos de api-drinks no llegan allá (y viceversa). Cada servicio ignora
referencias que no son suyas (`cinemaplus-…` vs `drinks-…`). Para desplegar los
dos a la vez (Render), crear un segundo comercio sandbox en Wompi, o poner un
reenvío de eventos por prefijo de referencia.

## Flujo de trabajo: Gitflow

| Rama        | Sale de   | Entra a (vía PR)         | Método en GitHub | Para |
| ----------- | --------- | ------------------------ | ---------------- | ---- |
| `main`      | —         | —                        | —                | Lo que está en producción. Cada merge es una versión. |
| `develop`   | `main`    | —                        | —                | Integración de lo próximo a publicar. Rama por defecto. |
| `feature/*` | `develop` | `develop`                | **Squash**       | Una funcionalidad o cambio: `feature/mi-cambio`. |
| `release/*` | `develop` | `main` y luego `develop` | **Merge** a `main`; **Squash** a `develop` | Preparar una versión: `release/1.0.0`. Solo ajustes finales. |
| `hotfix/*`  | `main`    | `main` y luego `develop` | **Merge** a `main`; **Squash** a `develop` | Corrección urgente en producción. |

- **Nadie hace push directo** a `main` ni a `develop`: todo entra por pull request, con los checks de CI en verde.
- **En `develop` se usa squash:** cada feature queda como un solo commit con el título del PR.
- **En `main` se usa merge commit:** cada release o hotfix queda visible como una unidad.
- **Versiones:** cada una se etiqueta en `main` con [versionado semántico](https://semver.org/lang/es/). `v1` es Python y
  `v2` en adelante, Spring Boot.

### Las dos versiones

| Rama | Versión |
|---|---|
| `develop`, `main` | **Spring Boot**: la que opera |
| `python` | Python: se mantiene para poder volver a ella |

**Un cambio en los eventos, las rutas o la base va a las dos**: un PR a `develop` y otro a `python`. Las dos pasan las mismas
pruebas de [`contract/`](contract/README.md), y `contract/test_relevo.py` comprueba que se puede cambiar de una a otra sin
perder compras. Nunca deben correr las dos a la vez.

```bash
git switch develop && git pull
git switch -c feature/mi-cambio
# ...commits...
git push -u origin feature/mi-cambio   # abrir PR hacia develop → Squash and merge
```

## CI/CD

GitHub Actions (`.github/workflows/`) corre en cada PR hacia `main` o `develop`. Los rulesets exigen
estos checks; si se renombra un job, hay que actualizar `.github/rulesets/*.json`.

| Check | Qué revisa |
| ----- | ---------- |
| `Lint` | Ruff en las pruebas de contrato. |
| `Calidad y build` | Compila, pruebas, reglas de arquitectura y 90 % de cobertura en el dominio. |
| `Imagen Docker` | Construye la imagen y comprueba que arranca, sin red. |
| `Contrato (Kafka y HTTP)` | El flujo completo con Kafka, booking e inventory, y el cambio entre Java y Python. |

Con cada push a `develop` o `main` (es decir, al fusionar un PR), y solo si pasaron los checks, se
publica en Docker Hub **la misma imagen que se probó** (no se reconstruye):

- `develop` → `<usuario>/payment-service-cinema:develop` y `:<sha>`
- `main` → `<usuario>/payment-service-cinema:latest` y `:<sha>`

El flujo no despliega en ningún servicio (tampoco en Render): solo publica la imagen.

### Configuración en GitHub (una vez)

- **Rulesets:** `main` y `develop` se protegen importando `.github/rulesets/main.json` y
  `.github/rulesets/develop.json` en *Settings → Rules → Rulesets → Import a ruleset*. Exigen PR, los
  checks de la tabla de arriba, y no permiten borrar la rama ni forzar pushes. `main` solo acepta
  merge commit y `develop` solo squash.
- **Settings → General:** rama por defecto `develop`; permitir merge commits y squash (no rebase);
  activar *Automatically delete head branches*.
- **Secrets** (*Settings → Secrets and variables → Actions*): `DOCKER_USERNAME` y `DOCKER_TOKEN`
  (token de acceso de Docker Hub con permiso de escritura).
