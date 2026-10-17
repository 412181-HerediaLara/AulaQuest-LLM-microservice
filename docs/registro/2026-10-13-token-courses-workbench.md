# Token M2M de Courses en Workbench

**Fecha:** 2026-10-13
**Decisión anterior:** `application-workbench.yml` completaba una variable de token ausente con `local-gateway-m2m-token`, aunque `compose.workbench.yaml` ya enviaba `LLM_COURSES_SERVICE_TOKEN` vacío y el laboratorio obtiene credenciales OAuth de `platform-fixtures`.
**Motivo:** El fallback del perfil anulaba la configuración vacía del compose y hacía que el proveedor omitiera la emisión renovable por `client_credentials`.
**Regla vigente:** Un token estático vacío activa `ClientCredentialsCourseServiceTokenProvider`; Workbench mantiene `LLM_COURSES_SERVICE_TOKEN: ""`. Un despliegue puede proveer un token estático explícitamente.
**Fuentes:** `ClientCredentialsCourseServiceTokenProvider`, `compose.workbench.yaml` y `application-workbench.yml`.
**Documentos corregidos:** ADR-003, `application-workbench.yml`, `WorkbenchCourseTokenConfigurationTest`.
**Documentos históricos relacionados:** ADR-019 queda histórico; no define el fallback del perfil.
**Responsable:** Tema 07 — llm-service.
**Evidencia:** `./mvnw -pl app -Dtest=WorkbenchCourseTokenConfigurationTest test`.
