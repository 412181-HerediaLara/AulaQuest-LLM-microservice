# Respuestas administrativas tipadas — PR #174 F3

**Fecha:** 2026-10-13
**Decisión anterior:** Varias respuestas de administración y calibración referenciaban `ApiObject` o `ApiPage`; `ContractCoherenceTest` justificaba propiedades de DTO presentes en esas rutas como no declaradas.
**Motivo:** Los consumidores deben poder generar clientes tipados y validar propiedades reales emitidas por los DTO.
**Regla vigente:** Las rutas cubiertas usan schemas específicos que reflejan las propiedades wire en snake_case. Los cambios son aditivos y no quitan ni renombran propiedades. Las excepciones wire se reservan a propiedades de otro contrato o de la consola demo local.
**Fuentes:** `ProviderCredentialController`, `InstitutionalCalibrationController`, `CalibrationRunController`, DTOs de proveedor/calibración y `ContractCoherenceTest`.
**Documentos corregidos:** `docs/contracts/llm-service.openapi.yaml`, `docs/contracts/equipos/tema-12-backoffice-admin.md`, `docs/contracts/equipos/frontend-angular.md`, `ContractCoherenceTest`.
**Documentos históricos relacionados:** Informe de revisión del PR #174, hallazgo F3; registro `pr174-f3-contract-coherence`.
**Responsable:** Tema 07 — llm-service.
**Evidencia:** `./mvnw -Dtest=ContractCoherenceTest,OpenApiSecurityConsistencyTest,SnakeCaseHttpContractTest -Dsurefire.failIfNoSpecifiedTests=false test` en el reactor completo: `ContractCoherenceTest` 3/3, `OpenApiSecurityConsistencyTest` 7/7 y `SnakeCaseHttpContractTest` 1/1 en verde; `ContractCoherenceTest` redujo `KNOWN_UNDECLARED_WIRE_NAMES` de 53 a 10 entradas y los schemas nuevos resuelven su `$ref` (incluido `ChatResponse`). Queda pendiente fuera de alcance un `$ref` preexistente a `ProblemDetail` (operación `rejectCalibrationCancellation`).
