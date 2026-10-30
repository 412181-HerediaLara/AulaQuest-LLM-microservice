# Validación de permisos y organización

Base inicial: 75a3942f4a66799637e1eb91d21ed3337c9dc39d.
Base integrada: 2016a5331d08eb3e8a6164b9c9c0e56bbf1564c4.
Merge local: 4f8c84aaff7d0e1f5202c4f062b1367492aaae08, sin conflictos.
#364 y #361 se incorporaron durante el trabajo. #345 continúa abierta.

| Hallazgo | Estado y alcance |
|---|---|
| H01 | RESUELTO Y VALIDADO focalizadamente: SQL tenant en llamadas, agregados, usuarios y borradores; conteos, páginas y cursores. Capacidad GLOBAL permanece pendiente en H06. |
| H02 | RESUELTO Y VALIDADO focalizadamente: propietario antes del bypass y lecturas RAG acotadas; HTTP cruzado 404 y propio 200/204. |
| H03 | BLOQUEADO POR COORDINACIÓN: OpenAPI 4.34.0 permite heredar dueño registrado; no endurecerlo unilateralmente. |
| H04 | RESUELTO Y VALIDADO focalizadamente para curso: requireDelegatedActor con AUTHZ ON, scopes y Courses conservados; OFF/SHADOW compatibles. #364 añade su puente de alumno delegado. Globales pendientes en H06. |
| H05 | RESUELTO Y VALIDADO: transporte service validado y retirado del parser; persona y contradicciones rechazadas. |
| H06 | BLOQUEADO POR COORDINACIÓN con Identidad/Plataforma: autoridad GLOBAL sin inventar permisos. |
| H07 | BLOQUEADO POR COORDINACIÓN con productores: EnvelopeEntrante aún no refleja organización; AsyncAPI ahora 9.20.0 por #361. |
| H08 | Consistencia implementada y validada en materiales, agente, intentos, reversiones y recursos requeridos. Clasificación/presencia restantes BLOQUEADAS POR COORDINACIÓN con H07/H10. |
| H09 | BLOQUEADO POR COORDINACIÓN: servicio/ruta/audience/scope de Desafíos y directorio. |
| H10 | BLOQUEADO POR COORDINACIÓN: no editar V192–V197, backfill, defaults ni agregar migraciones. |
| H11 | IMPLEMENTADO: overlay workbench renderizado en off/shadow/on; smoke de reinicio bloqueado por script obsoleto. |
| H12 | DIFERIDO JUSTIFICADAMENTE: sin bloqueo frontend demostrado; respuesta pública conservada. |
| H13 | DIFERIDO JUSTIFICADAMENTE: bypass directo no necesario para acceso firmado vía fake-gateway. |
| H14 | RESUELTO Y VALIDADO por ejecución completa y cierre focalizado de formato; ver detalle siguiente. |

## Evidencia focalizada

Antes de H01/H02: 8 IT, 7 fallos, incluidos HTTP 200/204 cruzados. H05 y
contradicción Kafka también reproducidos antes de corregir. Después: 198 unitarios
y 29 IT sin fallos; puente adicional: 39 unitarios y 4 IT sin fallos.
PostgreSQL/Flyway reales; Courses/Users simulados. Sin llamadas pagas.

Los archivos económicos A/B/C no tienen diferencias propias contra develop.
Sin cambios de conversión, ledger, reservas, deuda, cuotas o selección/failover.

El script test-compose-restart.ps1 falló en un proyecto y puertos aislados:
`no such service: gateway-mock`. No acredita smoke. El render local sí verifica
las variables; no se modificó Compose base/server.

Sin push, PR, servidores, frontend, Taiga, credenciales, dependencias o migraciones.
No se afirma aislamiento universal en OFF ni cierre del rollout multi-organización.


## Resultado definitivo

- Árbol de integración: develop 2016a5331, con #361/#364 incorporadas.
- clean compile: BUILD SUCCESS.
- Ejecución completa: 9.345 unitarios del reactor (18 omitidos) y 1.826 IT
  (30 omitidos), cero fallos y cero errores en los reportes finales conservados.
- El verify sin filtros terminó sus tests y se detuvo después por dos detalles
  de Checkstyle. Se corrigieron exclusivamente saltos de línea y un punto Javadoc.
- Cierre sobre ese formato: verify con 29 unitarios y 13 IT seleccionados,
  Checkstyle cero violaciones, PMD y JaCoCo aprobados: BUILD SUCCESS.
  No se presenta ese último comando como una segunda ejecución integral sin filtros.
- jacoco:report y jacoco:check@check: BUILD SUCCESS.
- Cobertura app: 95,770538 % LINE y 96,045861 % INSTRUCTION.
- git diff --check: correcto. Umbral oficial y reglas intactos.
- Readiness: cero errores y tres advertencias. El scanner no reconoce todas las
  anotaciones calificadas; sus advertencias frontend no certifican el monolito Angular.
- Omisiones: condiciones existentes de modelos reales/perfiles de esquema y suites
  de integración deshabilitadas en el baseline; no se agregó ninguna omisión.

H14 se valida con la evidencia acumulada anterior. H11 conserva el smoke local
pendiente por el script que nombra servicios retirados. No se acredita E2E desplegado.
