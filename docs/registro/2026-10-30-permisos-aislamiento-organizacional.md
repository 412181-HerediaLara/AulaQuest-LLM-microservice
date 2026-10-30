# Correcciones posteriores a la migración de permisos

Base inspeccionada: `75a3942f4a66799637e1eb91d21ed3337c9dc39d` (develop).
PR #349 mergeada; #345 y #364 abiertas al preparar esta rama. No se integraron sus commits.

## Fronteras corregidas

Con MULTI_ORG_MODE=on, las lecturas administrativas de llamadas y borradores filtran
en SQL por organización confiable, antes de agregar, contar o paginar. Los cursores
de llamadas quedan vinculados a la organización; OFF conserva el binding anterior.
Las agregaciones generales de consumo y los candidatos de usuarios también se aíslan.
Los cálculos de capacidad compartida de credenciales no se convierten en saldos tenant.

RAG filtra documentos, PDF y jobs por el contexto vinculado. CourseAuthorization
verifica el propietario registrado antes del bypass administrativo. Un recurso ajeno
queda oculto; se conservan las operaciones legítimas del administrador de su organización.
La exploración interna de colas sin request no se convierte en una autorización HTTP.

Con AUTHZ_MODE=on, una delegación de persona en una operación de curso evalúa el mismo
RequirePermission del handler mediante requireDelegatedActor del starter 0.1.0.
El servicio y su scope se validan primero; se mantienen las verificaciones de Courses.
Las escrituras no usan permisos stale. OFF y SHADOW conservan el contrato M2M anterior:
este puente no agrega evaluación shadow de delegaciones. Los procesos autónomos no
reciben un requisito de permiso humano. No se define autoridad sobre recursos GLOBAL.

CreditRequestParameters reconoce organization_id exclusivamente como transporte de una
request service cuyo parámetro coincide con el recibido por el parser. Lo valida y retira
antes de construir filtros financieros. Una persona no puede seleccionar organización
mediante ese parámetro; se conserva la allowlist de todos los demás parámetros.

Materiales, menciones, intentos cerrados, reversiones y recursos requeridos rechazan
organizaciones contradictorias entre header y envelope antes del procesamiento. Se usa
la dead-letter existente y se preserva la redacción de URLs. No se redefine la presencia
obligatoria en envelopes históricos/globales ni se agregan reason_codes públicos.

El overlay local compose.workbench.yaml transporta AUTHZ_MODE, MULTI_ORG_MODE y
USERS_AUTHZ_BASE_URL. Defaults OFF; base y Compose del servidor no se modifican.

## Contratos y pendientes explícitos

- H03: BLOQUEADO POR COORDINACIÓN. OpenAPI 4.34.0 y el test de compatibilidad permiten
  heredar dueño de una cohorte registrada sin organización afirmada. Endurecerlo exige
  acordar el contrato; OFF se conserva. #345 modifica recorridos salientes relacionados.
- H06: BLOQUEADO POR COORDINACIÓN con Identidad/Plataforma: autoridad de plataforma
  para credenciales, catálogo, deployments y políticas GLOBAL. No crear permisos.
- H07: BLOQUEADO POR COORDINACIÓN: EnvelopeEntrante, additionalProperties=false y
  ausencia de organization_id deben alinearse con productores sin editar unilateralmente AsyncAPI.
- H08: la consistencia se corrige en los cinco ingresos indicados; la clasificación y
  obligatoriedad restantes de eventos globales/notificaciones siguen pendientes con H07/H10.
- H09: BLOQUEADO POR COORDINACIÓN: confirmar servicio/ruta/audience/scope del listado de
  Desafíos y del directorio de destinatarios. No se inventan contratos ni se cambia un token.
- H10: BLOQUEADO POR COORDINACIÓN: V192–V197 permiten filas sin organización. No se
  editan migraciones históricas, hace backfill, crea TUP ni agrega NOT NULL indiscriminado.
- H12: DIFERIDO JUSTIFICADAMENTE: el responder del starter conserva status/detail/error,
  pero no todas las extensiones comunes. No se demostró un bloqueo frontend que autorice
  cambiar la forma pública en esta corrección.
- H13: DIFERIDO JUSTIFICADAMENTE: el bypass directo workbench no representa el acceso
  normal mediante fake-gateway con identidad. No se debilita seguridad para habilitarlo.

## Economía preservada

CREDITS_V1 sigue siendo 100.000 Créditos/USD. USD es la autoridad del ledger. Sin wallets,
presupuestos institucionales nuevos ni financiación por keys personales. Los archivos de
las correcciones A/B/C (PersonalTutorAttempt, CourseBudgetService y AiCallLogRepository)
no se modifican en esta rama. Tampoco se cambia selección/failover de proveedores.

## Evidencia

AdministrativeOrganizationIsolationIT reprodujo 7 fallos de 8 casos antes de corregir;
incluyó HTTP 200/204 sobre recursos ajenos. Después pasa, con una prueba positiva adicional.
La regresión de contradicción Kafka también falló antes de la corrección.
La última batería combinada pasó 198 unitarios y 29 IT; el puente adicional de delegación
pasó después 39 unitarios y 4 IT. PostgreSQL real; Courses/Users simulados; ningún proveedor pago.

Render de Compose comprobado en off/shadow/on sin imprimir secretos. El script oficial
test-compose-restart.ps1 fallaba porque pedía gateway-mock, servicio retirado del overlay actual.
Se adaptó al login fixture de fake-gateway con compose.smoke.yaml (proyecto descartable, puertos
solo en 127.0.0.1, redes internas propias) y el smoke de reinicio pasó: el Golden Set y su caso
persisten tras docker compose restart.
El gate definitivo y los pendientes de integración se registran en evidence/MIGRATION-VALIDATION.md.

Sin modificaciones de OpenAPI 4.34.0, AsyncAPI 9.20.0, catálogo, scopes, dependencias,
migraciones, servidores, frontend o Taiga. Sin push ni publicación de PR.

## Integración concurrente y gate

Durante el gate avanzó develop a 2016a5331: se mergearon #364 y #361.
Se incorporaron mediante merge local sin conflictos, sin tocar AGENTS.md/CLAUDE.md.
AsyncAPI pasa a 9.20.0 por ese baseline, no por una modificación contractual propia.
El primer verify integrado encontró dos fallos unitarios: dependencia web/persistencia
introducida en CourseAuthorization y falso negativo del inventario de guards RAG.
Se extrajo CourseOrganizationQueryPort y se reconoció el guard real
requirePermittedMaterialManager en el inventario mecánico, sin desactivar reglas.
Sus pruebas de seguridad y la comprobación arquitectónica pasan focalizadamente.
Se repite compilación y verify completos porque cambió el código definitivo.


El cierre completo ejecutó 9.345 unitarios del reactor y 1.826 IT, sin fallos/errores.
Tras dos ajustes exclusivamente de formato, verify focalizado (29 unitarios/13 IT)
pasó con Checkstyle, PMD y JaCoCo. Reporte y check adicionales pasaron. Cobertura app
LINE 95,770538 %. No se afirma un segundo verify sin filtros después del formato.
El detalle, omisiones y bloqueos están en evidence/MIGRATION-VALIDATION.md.
