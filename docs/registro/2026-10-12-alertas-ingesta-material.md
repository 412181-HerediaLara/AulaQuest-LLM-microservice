# Alertas y métricas de la ingesta de material: verificación y amarre al contrato

Fecha: 2026-10-12. Épica G03 — RAG y consulta de material (HU 4008, tareas 7618 y 7619).

## Qué se hizo

Se cerraron los "medibles" pendientes de las dos tareas de observabilidad de la ingesta por
referencia, contra el contrato bilateral con Cursos
(`docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml` v1.2.0).

### 7618 — Alertas con los códigos y eventos nuevos

- Se agregó `docs/05-operacion-y-despliegue/02-observabilidad/alertas/rag-alerts.tests.yml`, que
  con `promtool test rules` verifica que las alertas **se disparan**:
  - `RagMaterialIndexingFailed` ante un fallo con un código canónico nuevo
    (`failure_reason="HASH_MISMATCH"`).
  - `RagMaterialResultMissing` ante un material terminal sin ninguno de los dos resultados.
  - `RagMaterialMetricDetailSaturated` ante el detalle por material saturado.
- Se agregó `scripts/validate-rag-alerts.sh` (promtool local, o imagen `prom/prometheus` vía Docker,
  o se omite sin fallar) y el test `RagAlertsPromtoolTest`, que lo corre cuando hay `promtool`.
- Se documentó la entrega del archivo de reglas al Prometheus de plataforma en
  `docs/05-operacion-y-despliegue/02-observabilidad/README.md`.

### 7619 — Métricas etiquetadas por material y versión

- El "medible" (métricas visibles en `/actuator/prometheus` con `materialId`/`version`) ya estaba
  cubierto por `ActuatorManagementPortIT`; no se tocó.
- Se agregó a `RagMetricsTest` el amarre de los **ocho códigos** canónicos del contrato a la serie
  `llm.rag.ingestion.material.results{outcome="failed",failure_reason=…}` que consume la alerta.

## Alcance

- Solo observabilidad de test/docs. No cambia el flujo de negocio, el contrato ni las reglas de
  calidad.

## Pendiente

- Cargar `rag-alerts.yml` en el `rule_files` del Prometheus compartido (entrega a Tema 11).
- Actualizar el estado de las tareas **7618/7619** en Taiga (seguían en `New`).
