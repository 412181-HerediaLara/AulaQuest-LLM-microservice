# Integración con Codex y modelos habilitados por proveedor

Fecha: 2026-11-14. Aditivo. Sin migración. Diseño en [ADR-035](../00-gobierno-y-evolucion/adr/ADR-035-integracion-con-codex-y-modelos-habilitados.md).

## Qué cambia

El alumno puede conectar su cuenta de ChatGPT y usar los modelos de Codex como un proveedor BYOK más
(`chatgpt-codex`, etiqueta `ChatGPT (Codex)`). La conexión es por autorización de dispositivo iniciada por el
servidor, con el estado del intento sellado y sin tabla; los tokens viven en el Vault y el refresh se serializa por
credencial. Toda llamada usa la Responses API con `store: false`.

- Cuatro rutas nuevas: `POST /me/assistant-key/chatgpt-codex/device-authorization` y su `poll` (permiso
  `llm.assistant-key.manage`), y `POST /admin/byok-models/catalog` y `DELETE /admin/byok-models/catalog/{deploymentId}`
  (permisos `llm.catalog.read` y `llm.catalog.write`). Ningún permiso nuevo.
- `PUT /courses/{courseId}/student-key-policy` acepta varios `models` con el mismo `provider` y `function`; el orden de
  la lista es la prioridad y el turno usa el primero utilizable. Repetir el mismo despliegue responde 422. La respuesta
  conserva la forma actual.
- `/admin/byok-models` incluye los modelos de Codex dados de alta por el ADMIN, que viven en `llm.model_deployments`
  sin credencial del sistema.
- Los errores de la credencial se mapean a las razones existentes del 424 `LLM_STUDENT_KEY`; la autorización de
  dispositivo responde 410 con un handle vencido o ajeno y 502 si el proveedor falla, sin texto del proveedor.
- `chatgpt-codex` queda apagado por defecto en `llm.student-keys.admitted-providers`.

## Habilitación

Sigue el checklist manual de [BYOK](../06-operacion-calidad-y-pruebas/byok-habilitacion-de-proveedores-y-modelos.md)
(sección 7) con una cuenta real antes de agregar `chatgpt-codex` a `admitted-providers`.
