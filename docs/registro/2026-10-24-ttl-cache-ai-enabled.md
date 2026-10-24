# Caché de `ai_enabled`: de 60 s a 10 s

Fecha: 2026-10-24. Rama: `fix/ai-enabled-cache-ttl` (desde `origin/develop` 982266796).
Sin cambios de contrato ni migraciones; en Java solo cambia el default del `@Value`.

## Decisión anterior

`GatewayCourseAiEnabledClient` cacheaba `ai_enabled` por cohorte 60 s (default del `@Value`
`llm.courses.ai-enabled-cache-ttl-seconds`). La propiedad no figuraba en `application.yml` y
`compose.server.yaml` no pasaba la variable, así que en el servidor no se podía cambiar desde el `.env`.

## Motivo

Courses no publica un evento cuando cambia `ai_enabled`: al pasar un curso a «con IA» o «sin IA», el
tutor, el evaluador y el generador seguían con el modo anterior hasta 60 s.

## Regla vigente

1. La caché de `ai_enabled` dura **10 s** (`LLM_COURSES_AI_ENABLED_CACHE_TTL_SECONDS`, declarada en
   `application.yml`, `compose.server.yaml` y `.env.example`). El default del `@Value` de Java también
   pasa a 10 s, para que no haya dos valores por defecto distintos.
2. Todo lo demás del cliente no cambia: una sola consulta en vuelo por cohorte, timeout 1,5 s, espera de
   10 s tras una falla, último valor conocido ante 4xx/5xx/timeout y permiso de calibración a 3 s.

## Costo

No hay sondeo: solo se consulta cuando llega un pedido de IA con la caché vencida. El tope es de 6 `GET`
por minuto por cohorte en uso (20 cohortes activas ≈ 120 por minuto). Medición en el server 2 al
2026-10-24: carga de 1,1 a 1,4 sobre 4 CPU, `llm-service` al 1 % y `course-service` al 0,9 % de CPU; el aumento
no se nota. Con Courses caído, cada 10 s (antes 60 s) un pedido espera hasta 1,5 s antes de usar el
último valor.

## Pendiente

Invalidar la caché con un evento de Courses (P9 paso 2 de
[09-modo-ia-por-curso](../03-capacidades-de-ia/09-modo-ia-por-curso.md)); requiere acordarlo con Tema 02.

## Documentos corregidos

- `docs/03-capacidades-de-ia/09-modo-ia-por-curso.md` (§2, §3 y P9).
- `docs/contracts/equipos/tema-02-cursos-y-matricula.md` (cómo lo usa Tema 07).
- `docs/03-capacidades-de-ia/08-registro-de-consumo-de-ia.md` (de dónde sale `course_ai_enabled`).

## Evidencia

Pruebas de `GatewayCourseAiEnabledClientTest` y `GatewayCourseAiEnabledClientCalibrationTest`, más el gate
completo (`./mvnw verify`).
