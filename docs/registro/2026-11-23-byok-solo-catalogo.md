# BYOK solo desde su catálogo

Fecha: 2026-11-23. Cambio aditivo con migración V333 (`llm-service.openapi.yaml` 4.133.0).

- **Brecha.** El catálogo BYOK de V302 se sumó a los modelos de las credenciales de la organización: un mismo modelo aparecía una vez por credencial (22 filas de Groq, 11 de `openai/gpt-oss-120b`), con una habilitación por despliegue y cursos atados a la credencial de una persona.
- **Decisión.** BYOK sale solo del catálogo (ADR-037): ninguna consulta BYOK lee las credenciales de la organización, y `PUT /admin/byok-models` y `PUT .../student-key-policy` rechazan con 422 un despliegue que no es del catálogo. Gemini y Anthropic pasan a ser proveedores nativos del catálogo (conocidos `gemini` y `anthropic`, adaptador derivado del id, URL fija). Un modelo aparece una sola vez por proveedor y alcance; el alta repetida, también la de un curso contra la organización, es 409 con el lugar donde ya está. La migración V333 lleva al catálogo lo que ya estaba marcado o fijado, una vez por modelo.
- **Lo que no cambia.** `admitted-providers`, credenciales de la organización, Codex device login, `/model-assignments`, `/function-policies` y el Cuaderno.
- **Documentos.** ADR-037 (reemplaza la regla de coexistencia de ADR-036), OpenAPI 4.133.0, Migración V333.
- **Pruebas.** `ByokNativeCatalogIT`, `ByokProviderServiceTest`, `ByokProviderIdTest`, `ByokProviderAdminIT`, `CourseByokCatalogIT`, `OpenApiContractTest`.
