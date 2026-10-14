# Coherencia de propiedades wire — PR #174 (F3)

**Fecha:** 2026-10-13
**Decisión anterior:** `ContractCoherenceTest` permitía un conjunto amplio de nombres sin una explicación específica por propiedad.
**Motivo:** La prueba encontró nombres emitidos por DTOs para rutas no documentadas y respuestas que aún usan schemas genéricos o incompletos.
**Regla vigente:** Cada excepción identifica el nombre wire y el DTO/ruta o schema pendiente. El mapa de excepciones tiene que coincidir exactamente con los nombres que la prueba detecta; no admite nombres nuevos ni excepciones obsoletas.
**Fuentes:** `ContractCoherenceTest`, `OpenApiContractTest`, `docs/contracts/llm-service.openapi.yaml` y DTOs de los controladores.
**Documentos corregidos:** `docs/contracts/equipos/frontend-angular.md`, `ContractCoherenceTest`.
**Documentos históricos relacionados:** Informe de revisión del PR #174, hallazgo F3.
**Responsable:** Tema 07 — llm-service.
**Evidencia:** `./mvnw -pl app -Dtest=ContractCoherenceTest test` (3 pruebas OK); la lista observada y la lista justificada coincidieron exactamente.
