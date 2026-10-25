# Adopción de Jev (decisiones tipadas) en el clasificador del tutor y en la moderación del chat

Fecha: 2026-10-25. Problema: `prob-jev-decisions` (sin HU de Taiga). OpenAPI 4.26.0 aditivo; sin migración.

## Decisión anterior

[ADR-025](../00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md) dejó a Jev (TypeSafe) como opcional y detrás de un puerto propio (`DecisionPort`), supeditado a medir costo y latencia frente a clasificadores locales o structured outputs para RAG/grounding. En la [ficha 19 de moderación](../02-arquitectura-y-plataforma/19-moderacion-orden-de-proveedores.md) quedó recomendado solo como triage desactivado por defecto, sin contemplarlo como juez ni como modelo elegible en la cadena de moderación ni en el clasificador de intención del tutor.

## Motivo

Jev (`typesafe/jev-1.13`, servido por OpenRouter en `POST /api/alpha/decisions`) es un modelo de decisiones tipadas veloz (~400 ms) y de costo marginal acotado. Permite clasificar la intención del alumno en el tutor sin depender de un modelo generativo completo, y suma un clasificador alternativo en la moderación social del chat (como principal o respaldo). No requiere un `DecisionPort` desacoplado en el dominio: se integra a través del AI Gateway (M1) de forma aditiva.

## Regla vigente

1. **Tipo de modelo `decision`**: se incorpora a los enums `kind` de `ProviderCredentialModel`, `DiscoveredProviderModel`, `ProviderModelRegistration`, `CourseModelDeployment` y `CourseAiSetupInput`. Solo aplica a `typesafe/jev-*`. Pedir `decision` para otro modelo o `chat`/`moderation` para Jev responde 400 `validation_error` (`field: model_id`). No responde chat. Ocupa uno de los 3 modelos por proveedor.
2. **Descubrimiento y catálogo**: "Probar conexión" de una credencial de OpenRouter (global, de curso o personal "Mis keys") ofrece Jev con `kind: decision` y `recommended_for: []`, figure o no en `/models`. Registrarlo sin `kind` lo infiere del nombre (`typesafe/jev-*`).
3. **Funciones admitidas**: Jev solo es elegible en el clasificador del tutor (`moderator`: global, por curso y con key personal del docente) y en la moderación social del chat (`social_moderation`, principal o respaldo, como clasificador distinto del safeguard y de omni). Cualquier otra asignación (global, curso o key personal) responde 422 `LLM_DEPLOYMENT_KIND_MISMATCH`.
4. **Invocación y fallback en tutor**: el clasificador del tutor (`moderator`) invoca Jev enviando `state` con el mensaje del alumno sin envolver y 5 criterios fijos; mapea la categoría elegida a `TutorIntent` y registra `prompt_version = intent-jev-v1`. Si Jev falla (timeout, error de proveedor, respuesta ilegible), el clasificador no decide y el mensaje sigue al tutor sin interrumpir la experiencia del alumno.
5. **Moderación social del chat**: se incorpora el clasificador `JEV` (`JevModerationAdapter`) con su propio timeout, mapa de severidad en `application.yml` y breaker dedicado. El rol de triage propuesto en la ficha 19 sigue sin implementar; se recomienda usarlo de respaldo hasta grabar corpus y examen (R3).
6. **Pruebas de modelo y key**: `POST /admin/provider-credentials/{credentialId}/test-model` con Jev responde 422 `LLM_DEPLOYMENT_KIND_MISMATCH` sin llamar al proveedor (manda un chat). `POST /courses/{courseId}/personal-keys/{function}/probe` con Jev manda una decisión fija de prueba en vez de un chat.

## Fuentes

- Problema `prob-jev-decisions` (`specs/001-jev-decisions/spec.md`, `plan.md`, `research.md`, `data-model.md`).
- `docs/contracts/llm-service.openapi.yaml` versión 4.26.0 (parche aprobado en OK #2).
- ADR-025 y ficha 19 de moderación.

## Documentos corregidos

- `docs/contracts/llm-service.openapi.yaml`: versión 4.26.0, adición de `decision` a los 5 enums `kind`, notas de la versión y descripciones de `personal-keys`, `test-model` y `candidates`.
- `docs/00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md`: notas de estado (2026-10-25) sobre adopción de Jev solo en clasificador y moderación vía AI Gateway.
- `docs/02-arquitectura-y-plataforma/19-moderacion-orden-de-proveedores.md`: nota de estado (2026-10-25) en §4.4 sobre elegibilidad como principal o respaldo y estado no implementado del triage.
- `docs/registro/README.md`: incorporación del registro en la tabla de cambios.

## Históricos relacionados

- `docs/registro/2026-10-25-key-personal-mas-funciones.md`.
- `docs/00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md`.
- `docs/02-arquitectura-y-plataforma/19-moderacion-orden-de-proveedores.md`.

## Responsable

Equipo LLM (dispatched worker U08), bajo especificación aprobada (OK #1 y OK #2).

## Evidencia de prueba

- Pruebas de contrato ejecutadas en el módulo `app`: `OpenApiContractTest`, `LlmErrorCodeContractTest`, `ContractCoherenceTest`, `ContractSnakeCaseTest`, `OpenApiSecurityConsistencyTest`.
- Parche OpenAPI aplicado y verificado exactamente contra `contracts/openapi-4.26.0.patch`.
