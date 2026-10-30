# fix(llm): harden permissions and organization isolation

La migración de permisos dejó consultas administrativas y recursos RAG que podían
atravesar organizaciones, además de diferencias en delegación M2M y transporte de
organización. Esta rama acota esas fronteras sin cambiar la economía ni los contratos.

## Cambios

- Aislamiento SQL de lecturas administrativas, agregados, conteos, páginas y cursores.
- Propietario de cohorte comprobado antes del bypass administrativo RAG.
- Permiso de persona delegada mediante el starter en operaciones de curso con AUTHZ ON.
- Transporte `organization_id` de servicio validado y separado de filtros financieros.
- Rechazo de contradicciones organizacionales en cinco ingresos Kafka.
- Configuración local workbench y smoke descartable por fake-gateway, con login fixture.

Se conservan DTO, endpoints, errores públicos, scopes, permisos del catálogo,
migraciones, USD como ledger canónico y CREDITS_V1 (100.000 Créditos/USD).
Las correcciones económicas A/B/C y selección/failover no se modifican.
OFF/SHADOW conservan su compatibilidad documentada; no se activa ENFORCE.

## Validación

- Tests nuevos: `AdministrativeOrganizationIsolationIT`, `DelegatedBudgetPermissionIT`,
  `DelegatedCoursePermissionTest`, `CreditRequestParametersTest`, `EnvelopeValidationTest`,
  `CourseMaterialListenerTest` y `GoldenSetAuthorizationTest`. Las IT de H01/H02
  reproducían HTTP 200/204 cruzados antes de la corrección.
- `./mvnw clean verify` sin filtros: BUILD SUCCESS. 9.408 unitarios (18 omitidos) y
  1.852 IT (30 omitidos), sin fallos; Checkstyle y PMD con 0 violaciones; jacoco:check aprobado.
- Cobertura `app`: 95,82 % de líneas y 96,08 % de instrucciones (umbral 90 %).
- `git diff --check` y `./mvnw jacoco:report`: correctos.
- Smoke de reinicio en stack aislado (fake-gateway con login fixture): el Golden Set y
  su caso persisten tras `docker compose restart`.

Detalle: [`evidence/MIGRATION-VALIDATION.md`](MIGRATION-VALIDATION.md).

## Pendientes externos y riesgos

| Pendiente | Responsable | Impacto y bloqueo |
|---|---|---|
| H03: contexto M2M obligatorio frente a herencia de dueño registrado | Identidad y consumidores | Cambiarlo requiere acuerdo; no bloquea revisar esta corrección compatible, sí el rollout estricto. |
| H06: autoridad sobre GLOBAL | Identidad/Plataforma | Administración compartida aún requiere decisión; bloquea declarar aislamiento completo. |
| H07/H08: envelope de entrada, presencia organizacional y eventos globales restantes | Productores/consumidores Kafka | Coordinación contractual; bloquea el cierre completo del rollout. |
| H09: rutas, audience y scopes de Desafíos/directorio | Equipos propietarios e Identidad | Recorridos afectados siguen pendientes; no se inventan sustitutos. |
| H10: nulabilidad e invariantes persistidas | Plataforma y responsables de datos | Sin backfill ni nuevas migraciones no autorizadas; bloquea garantías universales de persistencia. |

Esta PR puede revisarse como hardening incremental. No acredita que toda la plataforma
sea segura para múltiples organizaciones ni que los cambios estén desplegados.
Sin frontend, Taiga, servidores, credenciales ni configuración de producción.
