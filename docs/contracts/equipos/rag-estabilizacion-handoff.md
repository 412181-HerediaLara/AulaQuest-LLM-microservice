# Handoff RAG — estabilización interna

No se modifican interfaces públicas ni se requiere cambiar repositorios, DTO, listeners,
configuración o despliegues de consumidores. La verificación desplegada queda pendiente.

## Matriz de compatibilidad

| Consumidor | Contrato actual | Comportamiento preservado | Evidencia | Cambios externos |
|---|---|---|---|---|
| Courses | courses.events / llm.events, envelope v1 | FILE/LINK/VIDEO/REPOSITORY y resultados de ingesta | Fixtures de DTO, listener y resultados ejecutados; cierre del gate en reporte | NINGUNO |
| Tutor | Puertos internos y /tutor/interactions | Retrieval, abstención y fallbacks | Suite Tutor/RAG ejecutada; cierre del gate en reporte | NINGUNO |
| Chat/Comunidad/Agente | AGENT_MENTION_RESOLVED y citas | Evento, texto y formato de citas | Suite interna; E2E externa pendiente | NINGUNO |
| API Gateway | Rutas /api/llm existentes | Métodos, identidad, scopes y delegación | Tests de autorización ejecutados; E2E Gateway pendiente | NINGUNO |
| Back Office | APIs administrativas existentes | Gestión y lectura de estado | Inspección estática; E2E pendiente | NINGUNO |
| Frontend de Cursos/laboratorios | DTO públicos actuales | Estados y errores existentes | No certificar navegador desplegado; E2E pendiente | NINGUNO |

Los JSON y esquemas vigentes siguen en OpenAPI/AsyncAPI; este documento no crea otro contrato.
No se agregan diagnósticos públicos ni nuevos estados.

## Cambios observables por corrección de defectos

Una continuación con historial no recibe ni alimenta la caché compartida de preguntas iniciales.
Esto puede invocar al modelo en vez de entregar una respuesta privada de otra conversación.
El replay idempotente permanece separado de esa caché y conserva su contrato anterior.
Workers sin ownership no pueden enlazar/activar por el atajo de deduplicación.
Las descargas que no terminan se cierran por el timeout interno ya existente.
Las métricas del reporter corresponden a transacciones confirmadas.

## Límite de retiro

V190 conserva evidencia del retiro incluso sin material indexado. No convierte la hora de registro en
orden causal ni bloquea una republicación de versión 1. FILE/LINK/VIDEO no ofrecen versión monotónica.
Tampoco se supone que un documento canónico deduplicado tenga la versión de cada material que lo enlaza.
La protección completa contra retiros/publicaciones antiguos requiere resolver esa ambigüedad y queda
fuera de estas correcciones compatibles. No hay una adaptación de Courses obligatoria para esta PR.

## Checklist E2E pendiente

Publicar y retirar material real; consultar como alumno y docente; verificar otra cohorte/conversación;
ver resultados en Courses; comprobar fallback, créditos y replay; verificar estados/errores en el frontend.
Las pruebas locales no certifican calidad académica ni el despliegue de otros equipos.
