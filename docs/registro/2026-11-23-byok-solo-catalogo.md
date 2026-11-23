# BYOK solo desde su catálogo

Fecha: 2026-11-23. Migración V333 (`llm-service.openapi.yaml` 4.133.0). Aditivo en el esquema, pero cambia el comportamiento: se despliega junto con el front (2026-P4-FE/2026-PIV-TPI-FE#3171).

- **Brecha.** El catálogo BYOK de V302 se sumó a los modelos de las credenciales de la organización: un mismo modelo aparecía una vez por credencial (22 filas de Groq, 11 de `openai/gpt-oss-120b`), con una habilitación por despliegue y cursos atados a la credencial de una persona.
- **Decisión.** BYOK sale solo del catálogo (ADR-037): ninguna consulta BYOK lee las credenciales de la organización, y `PUT /admin/byok-models` y `PUT .../student-key-policy` rechazan con 422 un despliegue que no es del catálogo. Gemini y Anthropic pasan a ser proveedores nativos del catálogo (conocidos `gemini` y `anthropic`, adaptador derivado del id, URL fija). Un modelo aparece una sola vez por proveedor (comparado por su id público) y alcance; el alta repetida, también la de un curso contra la organización, es 409 con `params.scope`. Si el ADMIN carga un modelo que un curso ya tenía, el de la organización lo reemplaza en el curso. La migración V333 lleva al catálogo lo que ya estaba marcado o fijado, una vez por modelo y sin copiar a un curso lo que la organización ya tiene.
- **Lo que no cambia.** `admitted-providers`, credenciales de la organización, Codex device login, `/model-assignments`, `/function-policies` y el Cuaderno.
- **Documentos.** ADR-037 (reemplaza la regla de coexistencia de ADR-036), OpenAPI 4.133.0, Migración V333.
- **Pruebas.** `ByokNativeCatalogIT`, `ByokCatalogOnlyMigrationIT`, `ByokCatalogPersistenceIT`, `ByokProviderServiceTest`, `ByokProviderIdTest`, `ByokProviderAdminIT`, `CourseByokCatalogIT`, `OpenApiContractTest`.

## Operación: lo que V333 no mudó

`llm.byok_catalog_only_skipped` tiene una fila por deployment y por curso que lo tenía fijado, con su motivo:

- `UNREADABLE_PROVIDER_ID`, `PROVIDER_REMOVED` (evaluado en el alcance original) y `BASE_URL_CONFLICT` (otra URL base para un id de proveedor que ya tiene una): no se mudó, perdió su marca y sus fijados.
- `KEPT_IN_COURSE`: quedó en el curso junto a un modelo igual de la organización que no está habilitado, porque pasarlo le habría quitado el acceso al curso y copiar la marca lo habría habilitado en todos los cursos. Conserva su acceso; el ADMIN decide si habilita el de la organización (y entonces el docente puede fijarlo). `credential_id` es nulo si ya era una copia del catálogo.

Conviene correr V333 primero sobre una copia de producción y, después del deploy, revisar:

```sql
-- Todo lo registrado, por motivo.
SELECT reason, organization_id, provider, model_id, pinned_course_cohort_id, had_admin_mark
  FROM llm.byok_catalog_only_skipped
 ORDER BY reason, organization_id, provider, model_id;

-- Cursos que tenían fijado algo que no se mudó y quedaron sin ningún modelo: sus alumnos no tienen BYOK
-- hasta que alguien cargue el modelo en el catálogo y el docente lo vuelva a fijar.
SELECT DISTINCT s.organization_id, s.pinned_course_cohort_id
  FROM llm.byok_catalog_only_skipped s
 WHERE s.reason <> 'KEPT_IN_COURSE' AND s.pinned_course_cohort_id IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM llm.course_student_key_model p
                    WHERE p.organization_id = s.organization_id
                      AND p.course_cohort_id = s.pinned_course_cohort_id);

-- Fijados que quedaron y la cadena del alumno descarta: el modelo no está vigente o no está habilitado
-- para el Agente de código. Después de V333 no debería haber ninguno que venga de la migración.
SELECT p.organization_id, p.course_cohort_id, p.provider, p.model_id, d.state,
       coalesce(e.code_agent_enabled, false) AS enabled
  FROM llm.course_student_key_model p
  JOIN llm.model_deployments d ON d.id = p.deployment_id
  LEFT JOIN llm.byok_enabled_model e ON e.deployment_id = d.id AND e.organization_id = p.organization_id
 WHERE p.function = 'code_agent' AND (d.state <> 'ENABLED' OR NOT coalesce(e.code_agent_enabled, false));
```
