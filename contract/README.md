# Pruebas de contrato de payment

Prueban payment **desde fuera** (Kafka, HTTP y su base), con un Wompi simulado. No importan código del servicio:
sirven igual para la versión en Python y para la de Java. Son las K1–K9 de `PLAN_MICROSERVICES.md` §4.1.

| Archivo | Qué cubre |
|---|---|
| `test_kafka.py` | K1–K8: cobros, duplicados, rechazos, mensajes rotos y Kafka caído; K10: la traza sigue en lo que publica |
| `test_saga.py` | K9: la compra completa, con booking e inventory reales |
| `test_http.py` | Rutas que usan la web, booking y Wompi |
| `test_relevo.py` | Cambio de Python a Java y de vuelta, sin perder compras |

```bash
# Desde payment-service-cinema
docker build -t payment-service-cinema:spring .
docker build -t payment-service-cinema:contract https://github.com/anvorja/payment-service-cinema.git#python
docker build -t booking-service-cinema:contract ../booking-service-cinema
docker build -t inventory-service-cinema:contract ../inventory-service-cinema
pip install -r contract/requirements.txt
cd contract && pytest
```

- Usan contenedores y puertos propios: no tocan el entorno de desarrollo.
- Se prueba la versión en Spring. `PAYMENT_IMAGE=payment-service-cinema:contract pytest` prueba la de Python.
- Sin las imágenes de booking e inventory, K9 se omite.
- Si algo falla, los logs quedan en `contract/ultima-ejecucion.log`.
- `schemas/` es una copia de los esquemas de `kafka-schemas-cinema`: si cambian allí, cópialos aquí.
