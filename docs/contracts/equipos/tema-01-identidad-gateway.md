# Contrato de integración — `llm-service` (Tema 07) ↔ Identidad / API Gateway (Tema 01)

> Fuente: decisión A-4 en [decisiones y pendientes](../../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md).
> Relación de infraestructura compartida; no existe un contrato de negocio entre ambos servicios.

## Estado: sin contrato funcional documentado — solo infraestructura compartida

`llm-service` no tiene endpoints ni eventos de negocio propios acordados con Tema 01. La relación
es de infraestructura compartida:

- El API Gateway es la única puerta de entrada HTTP de la plataforma; `llm-service` atiende detrás
  de él bajo `/api/llm/**`.
- Service Discovery (Eureka) no tiene dueño confirmado. `llm-service` se registra mediante
  `EUREKA_URL`, pero eso no reemplaza una prueba de descubrimiento y enrutamiento sobre la
  infraestructura real de la plataforma.
- El bus Kafka lo administra Tema 11 (Chat/Notificaciones), no Tema 01; su contrato está en
  [tema-11-chat.md](tema-11-chat.md).

## Qué necesita `llm-service` de Tema 01

No requiere una API de negocio. Como cualquier microservicio de plataforma, requiere que el Gateway:

- Enrute `/api/llm/**` al servicio.
- Inyecte identidad delegada, `traceparent` y `X-Request-Id`.
- Valide el JWT M2M antes de entregar la request a `llm-service`.

## 🔴 Punto abierto

Confirmar quién provee Gateway, Service Discovery y bus de eventos en producción, con sus fechas.
Mientras tanto `llm-service` desarrolla y prueba contra infraestructura stub; no hay un contrato de
negocio adicional que definir con Tema 01.
