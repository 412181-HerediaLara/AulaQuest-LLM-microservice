# Documentación del moderador al día con el código

**Fecha:** 2026-10-15
**Decisión anterior:** La documentación de EP-08 describía en varios lugares el diseño previo a INT-06 (apelaciones, incidentes y plan B `llm.moderation.human-loop.enabled`, contrato 1.2.0, scope `moderation:decide`, corte de 800 ms, reglas rápidas en `infrastructure/ai/`). La política versionada (MOD-H10a/b) y las reversiones de chat solo estaban en adendas y en el contrato, y no había un documento de entrada al moderador.
**Motivo:** Entre el 2026-10-02 y el 2026-10-15 el código cambió mucho más rápido que los documentos de arquitectura y planificación. El runbook de verificación usaba un scope que hoy responde `401`.
**Regla vigente:** No cambia ninguna regla ni contrato. Los documentos se alinean con el código de `develop` (PR #184) y con el contrato de moderación OpenAPI 4.0.1 / AsyncAPI 9.5.0. Los documentos de una etapa anterior se conservan con un aviso de histórico arriba, sin reescribirse.
**Fuentes:** `app/src/main/java/.../moderation/**`, `ModerationReversalListener`, `application.yml` (`llm.moderation`), migraciones `V84` a `V96` y `V140`, `CONTRATO-MODERACION-LLM-CHAT.md`, adendas `EP-08-moderation-policy-versions.md` y `EP-08-moderation-policy-calibration.md`.
**Documentos corregidos:** `02-arquitectura-y-plataforma/15-moderacion-vista-general.md` (nuevo), `16-moderacion-politica-versionada.md` (nuevo), `02-arquitectura-y-plataforma/README.md`, `04-estructura-del-backend.md`, `11-moderacion-corpus-editable.md`, `contracts/COBERTURA-DE-CONTRATOS.md`, `historias/ep-08/README.md`, `sprints/sprint-4/runbook-verificacion-moderacion.md`.
**Documentos históricos relacionados:** `epicas/ep-08.md` y `03-entregas/ep-08-verificacion.md` quedan como antecedente, con aviso del cambio y enlace a la vista general.
**Responsable:** Tema 07 — llm-service (EP-08).
**Evidencia:** Revisión de cada dato contra el código (rutas de los controllers, códigos de error, valores de `application.yml`, migraciones y tests de arquitectura); `git diff --check` y control de enlaces relativos de los archivos tocados. Sin cambios de código.
