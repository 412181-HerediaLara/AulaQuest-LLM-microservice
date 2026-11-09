# Correcciones posteriores a la migración de permisos

Base inspeccionada: `75a3942f4a66799637e1eb91d21ed3337c9dc39d` (develop). Durante el trabajo
develop avanzó a `2016a5331` (#364 y #361), integrado por merge local sin conflictos.
#345 sigue abierta y no se integró. Este documento es el único registro de la rama: el
cuerpo de la PR lo resume y no se versiona aparte.

## Fronteras corregidas

Con MULTI_ORG_MODE=on, las lecturas administrativas de llamadas y borradores filtran
en SQL por organización confiable, antes de agregar, contar o paginar. Los cursores
de llamadas quedan vinculados a la organización; OFF conserva el binding anterior.
Las agregaciones generales de consumo y los candidatos de usuarios también se aíslan.
Los cálculos de capacidad compartida de credenciales no se convierten en saldos tenant.
Los repositorios afectados ya no tienen un constructor que apague el filtro: siempre
reciben el contexto de organización, y los tests declaran el modo con el que corren.

RAG filtra documentos, PDF y jobs por el contexto vinculado. CourseAuthorization
verifica el propietario registrado antes del bypass administrativo. Un recurso ajeno
queda oculto (404 genérico); se conservan las operaciones legítimas del administrador
de su organización. El benchmark RAG administrativo, que recibe la cohorte en el cuerpo,
aplica la misma comprobación de dueño y delegación antes de correr o guardar un caso.
La exploración interna de colas sin request no se convierte en una autorización HTTP.

Con AUTHZ_MODE=on, una delegación de persona en una operación de curso evalúa el mismo
RequirePermission del handler mediante requireDelegatedActor del starter 0.1.0, con la
misma frescura que la ruta humana: `sensitive` declarado en la anotación, no inferido
del nombre del código. El servicio y su scope se validan primero; se mantienen las
verificaciones de Courses. OFF y SHADOW conservan el contrato M2M anterior: este puente
no agrega evaluación shadow de delegaciones. Los procesos autónomos no reciben un
requisito de permiso humano. No se define autoridad sobre recursos GLOBAL.

`CourseRouteDelegationCoverageTest` recorre todos los handlers que reciben una cohorte
(URI, query, variable o cuerpo) y falla si alguno no declara `@RequirePermission` o si,
fuera de la detección por URI, no llama a una guarda de CourseAuthorization con el id
del curso. Las rutas fuera de este mecanismo están listadas con su motivo: los pedidos
autónomos de Desafíos (sin código en el catálogo), las menciones del agente, la creación
de conversaciones del puente de alumno y la lectura de presets, que solo admite personas.

CreditRequestParameters reconoce organization_id exclusivamente como transporte de una
request service. La regla vive en ServiceOrganizationAssertion, compartida con
OrganizationScopeContext; el parámetro se valida y se retira antes de construir filtros
financieros. Una persona no puede seleccionar organización mediante ese parámetro.

Materiales, menciones, intentos cerrados, reversiones y recursos requeridos rechazan
a la dead-letter existente solo una contradicción real: header y envelope traen los dos
organization_id y no coinciden. Un evento con la organización en un solo lado sigue como
en develop, en cualquier modo multi-org, así ningún productor que la mande solo en el
header pierde eventos al desplegar. Se preserva la redacción de URLs y el consumidor de
recursos requeridos tiene una sola entrada, que siempre recibe los headers.

El overlay local compose.workbench.yaml transporta AUTHZ_MODE, MULTI_ORG_MODE y
USERS_AUTHZ_BASE_URL con defaults OFF (H11). El smoke de reinicio usa compose.smoke.yaml:
proyecto descartable, puertos solo en 127.0.0.1 y redes internas propias. Base y Compose
del servidor no se modifican.

## Estado de los hallazgos

| Hallazgo | Estado |
|---|---|
| H01 | Resuelto: filtro SQL por organización en llamadas, agregados, usuarios, borradores, conteos, páginas y cursores. |
| H02 | Resuelto: dueño antes del bypass administrativo RAG; recurso ajeno 404, propio 200/204. |
| H03 | Bloqueado por coordinación (ver abajo). |
| H04 | Resuelto para operaciones de curso: requireDelegatedActor con AUTHZ ON; cobertura de rutas verificada por test. |
| H05 | Resuelto: organization_id de servicio validado y retirado de los filtros de créditos. |
| H06 | Resuelto en el PR 3 (2026-11): sin autoridad de plataforma; ADMIN de cada organización (ver abajo). |
| H07 | Bloqueado por coordinación (ver abajo). |
| H08 | Parcial: contradicción header/envelope en cinco ingresos; el resto depende de H07/H10. |
| H09 | Bloqueado por coordinación (ver abajo). |
| H10 | Resuelto en el PR 3 (2026-11) para filas nuevas: V223 (ver abajo). |
| H11 | Resuelto: overlay workbench y smoke de reinicio en verde. |
| H12 | Diferido justificadamente (ver abajo). |
| H13 | Diferido justificadamente (ver abajo). |
| H14 | Resuelto: verify integral sin filtros sobre el árbol final (ver Gate). |

## Contratos y pendientes explícitos

- H03: BLOQUEADO POR COORDINACIÓN. OpenAPI 4.34.0 y el test de compatibilidad permiten
  heredar dueño de una cohorte registrada sin organización afirmada. Endurecerlo exige
  acordar el contrato; OFF se conserva. #345 modifica recorridos salientes relacionados.
- H06: RESUELTO en el PR 3 (2026-11). Se decidió no crear autoridad de plataforma ni permisos: cada organización administra lo suyo con su ADMIN, y `/admin/**` exige organización. Texto original: autoridad de plataforma
  para credenciales, catálogo, deployments y políticas GLOBAL. No crear permisos.
- H07: BLOQUEADO POR COORDINACIÓN: EnvelopeEntrante, additionalProperties=false y
  ausencia de organization_id deben alinearse con productores sin editar unilateralmente AsyncAPI.
- H08: la contradicción se corrige en los cinco ingresos indicados; la clasificación y
  obligatoriedad restantes de eventos globales/notificaciones siguen pendientes con H07/H10.
- H09: BLOQUEADO POR COORDINACIÓN: confirmar servicio/ruta/audience/scope del listado de
  Desafíos y del directorio de destinatarios. No se inventan contratos ni se cambia un token.
- H10: RESUELTO en el PR 3 (2026-11) para filas nuevas: V223 agrega CHECK (organization_id IS NOT NULL) NOT VALID a las tablas con organización, salvo catálogo y tablas que pueden registrar sin organización; el historial con NULL queda pendiente de VALIDATE CONSTRAINT. Texto original: V192–V197 permiten filas sin organización. No se
  editan migraciones históricas, hace backfill, crea TUP ni agrega NOT NULL indiscriminado.
- H12: DIFERIDO JUSTIFICADAMENTE: el responder del starter conserva status/detail/error,
  pero no todas las extensiones comunes. No se demostró un bloqueo frontend que autorice
  cambiar la forma pública en esta corrección.
- H13: DIFERIDO JUSTIFICADAMENTE: el bypass directo workbench no representa el acceso
  normal mediante fake-gateway con identidad. No se debilita seguridad para habilitarlo.
- Pedidos autónomos de Desafíos (`/v1/courses/{id}/practical-change-set-requests`): son
  M2M con AuthoringGatewayAuthorization y no tienen código de permiso en el catálogo, así
  que quedan fuera de la delegación de persona hasta que Identidad defina uno.

## Economía preservada

CREDITS_V1 sigue siendo 100.000 Créditos/USD. USD es la autoridad del ledger. Sin wallets,
presupuestos institucionales nuevos ni financiación por keys personales. Los archivos de
las correcciones A/B/C (PersonalTutorAttempt, CourseBudgetService y AiCallLogRepository)
no se modifican en esta rama. Tampoco se cambia selección/failover de proveedores.

## Evidencia

AdministrativeOrganizationIsolationIT reprodujo 7 fallos de 8 casos antes de corregir;
incluyó HTTP 200/204 sobre recursos ajenos. Después pasa, con una prueba positiva adicional.
La regresión de contradicción Kafka también falló antes de la corrección. Cada listener
tiene un test que verifica el rechazo antes de reservar, reclamar el curso o producir
efectos, y otro que confirma que la organización en un solo lado sigue procesándose.
PostgreSQL real; Courses/Users simulados; ningún proveedor pago.

Smoke de reinicio (scripts/test-compose-restart.ps1 con compose.yaml, compose.workbench.yaml
y compose.smoke.yaml, AUTHZ/MULTI_ORG off, proveedor fake): todos los contenedores healthy,
login fixture `profesor` sin headers de identidad forjados, Golden Set y caso de referencia
creados, `docker compose restart`, y el mismo Golden Set y caso persisten. El entorno se
eliminó con `down --volumes --remove-orphans`. No acredita E2E desplegado ni el modo ON
contra Users real.

Sin modificaciones de OpenAPI 4.34.0, AsyncAPI 9.20.0, catálogo, scopes, dependencias,
migraciones, servidores, frontend o Taiga.

## Gate

Árbol final de la rama, después de atender la revisión de la PR (2026-10-30):

- `./mvnw clean verify` sin filtros: BUILD SUCCESS (17:13 min). 9.428 unitarios del reactor
  (18 omitidos) y 1.852 IT (30 omitidos), sin fallos ni errores. Checkstyle y PMD con 0
  violaciones en todos los módulos; jacoco:check aprobado.
- Cobertura app: 95,85 % LINE (47.942/50.020) y 96,10 % INSTRUCTION (253.741/264.051).
- `git diff --check` y `./mvnw jacoco:report`: correctos.
- Una corrida previa falló solo en `Us232RealProviderGatewayIT.slowOpenAiCompatibleProviderTimesOutAndDoesNotBecomeALateSuccess`
  (timeout de 50 ms bajo carga, fuera del alcance de esta rama). Pasó 3 de 3 veces aislado y
  en la corrida completa que se registra arriba.
- Omisiones: condiciones existentes de modelos reales/perfiles de esquema y suites ya
  deshabilitadas en el baseline; no se agregó ninguna. Reglas, exclusiones y umbrales intactos.
