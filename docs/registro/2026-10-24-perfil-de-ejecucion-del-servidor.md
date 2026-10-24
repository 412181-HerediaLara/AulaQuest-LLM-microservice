# Perfil de ejecución del servidor: `prod` por defecto

Fecha: 2026-10-24. Rama: `fix/entorno-polling-calibracion-e2e`.
Origen: hallazgo M8 del informe local `informes/reporte-hallazgos-llm-2026-10-23.md` (tarea T22;
el directorio `informes/` no se versiona, la evidencia queda resumida en este registro).

## Problema

El despliegue del servidor corría con `SPRING_PROFILES_ACTIVE=dev` (definido en el `.env` del host,
no en el compose). Ese perfil activa beans y seeds de laboratorio en un entorno accesible a usuarios
reales:

| Clase | Perfil | Efecto |
|---|---|---|
| `MockChallengeEnablementAdapter` | `default`, `dev`, `test` | Adaptador mock de habilitación de desafíos |
| `InstitutionalCalibrationDemoSeed` | `dev`, `test` | Siembra calibración institucional de demo |
| `FakeFunctionDefaultsSeed` | `dev`, `test` | Siembra funciones con modelos fake |
| `RagSupportLabDefaultsSeed` | `dev`, `test` | Siembra política RAG de laboratorio |
| `FakeEmbeddingAdapter` | `dev`, `test` | Embeddings falsos |
| `EmbeddingPortProductionGuard` | `!dev & !test` | Falla el arranque si el `EmbeddingPort` no es real |

## Trampa detectada

Dejar `SPRING_PROFILES_ACTIVE` vacío **no** equivale a producción: Spring usa el perfil `default`, y
`@Profile({"default","dev","test"})` también matchea `default`. Por eso el compose usaba
`${SPRING_PROFILES_ACTIVE:-default}`, que en la práctica mantenía el mock activo.

## Cambio

`compose.server.yaml`: el perfil queda **fijo en `prod`**, no como valor por defecto. Antes era
`${SPRING_PROFILES_ACTIVE:-default}` y el `.env` del host lo pisaba; de hecho el incidente ocurrió
con `SPRING_PROFILES_ACTIVE=dev` en ese `.env`. Quien necesite el bot de prueba de Tema 05 debe
poner `dev` explícitamente en un `.env` local y usar otro compose, nunca este archivo.

## Verificación de arranque (obligatoria antes de desplegar)

`EmbeddingPortProductionGuard` exige un `EmbeddingPort` real. Hoy el único bean no-`dev` es
`DeploymentEmbeddingAdapter` (`@Primary @Component`, incondicional), y el deployment global de
embeddings es `onnx-local / multilingual-e5-base`.

```bash
# 1. El perfil efectivo
docker exec llm-service printenv SPRING_PROFILES_ACTIVE        # prod

# 2. El servicio arranca y queda healthy
docker ps --filter name=llm-service --format '{{.Status}}'

# 3. No se cargaron seeds ni mocks
docker logs llm-service 2>&1 | grep -iE "seed|Fake|Mock|profile" | head

# 4. El embedding real responde
docker exec -i llm-service sh -c 'read T; curl -s -H "Cookie: fu_at=$T" \
  http://tpi-plataforma.tail767776.ts.net:8080/api/llm/rag/documents?course_cohort_id=<id>'
```

## Estado de aplicación

Aplicado en el entorno compartido el **2026-10-24 03:39 UTC**:

| Paso | Resultado |
|---|---|
| Backup del `.env` | `.env.bak-20261024T003844Z` |
| `SPRING_PROFILES_ACTIVE` | `dev` → **`prod`** |
| Contenedor | recreado con `docker compose -f compose.server.yaml up -d llm-service` |
| Arranque | `Started LlmServiceApplication in 28.5 s` |
| Perfil activo en el log | `The following 1 profile is active: "prod"` |
| Health | `Up (healthy)` |
| `EmbeddingPortProductionGuard` | sin excepción: `DeploymentEmbeddingAdapter` resolvió el puerto |
| Smoke de API | `GET /api/llm/admin/providers` → `401` (vivo, sin credenciales) |
| Config de funciones | 7 filas, intacta |

Los seeds de moderación (`ModerationCorpusSeeder`, `ModerationGoldenSeeder`) no están gateados por
perfil, pero son idempotentes y reportaron `0 inserted`.

> El pendiente de T01 quedó resuelto el 2026-10-23: el override `llm.demo.force-ai-cohorts` se
> eliminó del código (`3dff6628d`) y `compose.server.yaml` ya no reenvía variables de demo (`4fa78306a`). El gate de IA vuelve a
> depender de `ai_enabled` de Cursos. Falta sólo revisar que el `.env` de cada host no conserve
> flags de demo ajenos a este compose.

## Rollback

Revertir la línea `SPRING_PROFILES_ACTIVE: "prod"` de `compose.server.yaml` (o fijar el perfil
anterior con un overlay explícito) y recrear `llm-service`. El cambio no incluye migraciones ni
borra datos: los registros sembrados previamente siguen en la base.

## Riesgo residual

Si el modelo ONNX no puede cargarse en el contenedor (archivos ausentes o ruta mal configurada), el
arranque con `prod` falla por el guard. **Probar primero en staging**; el guard existe justamente
para no indexar con vectores sin significado.
