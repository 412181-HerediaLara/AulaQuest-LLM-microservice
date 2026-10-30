# Validación de permisos y organización

Base inicial: 75a3942f4a66799637e1eb91d21ed3337c9dc39d.
Base integrada: 2016a5331d08eb3e8a6164b9c9c0e56bbf1564c4.
Merge local: 4f8c84aaff7d0e1f5202c4f062b1367492aaae08, sin conflictos.
#364 y #361 se incorporaron durante el trabajo. #345 continúa abierta.

| Hallazgo | Estado y alcance |
|---|---|
| H01 | RESUELTO Y VALIDADO: SQL tenant en llamadas, agregados, usuarios y borradores; conteos, páginas y cursores. Capacidad GLOBAL permanece pendiente en H06. |
| H02 | RESUELTO Y VALIDADO: propietario antes del bypass y lecturas RAG acotadas; HTTP cruzado 404 y propio 200/204. |
| H03 | BLOQUEADO POR COORDINACIÓN: OpenAPI 4.34.0 permite heredar dueño registrado; no endurecerlo unilateralmente. |
| H04 | RESUELTO Y VALIDADO para curso: requireDelegatedActor con AUTHZ ON, scopes y Courses conservados; OFF/SHADOW compatibles. #364 añade su puente de alumno delegado. Globales pendientes en H06. |
| H05 | RESUELTO Y VALIDADO: transporte service validado y retirado del parser; persona y contradicciones rechazadas. |
| H06 | BLOQUEADO POR COORDINACIÓN con Identidad/Plataforma: autoridad GLOBAL sin inventar permisos. |
| H07 | BLOQUEADO POR COORDINACIÓN con productores: EnvelopeEntrante aún no refleja organización; AsyncAPI ahora 9.20.0 por #361. |
| H08 | PARCIAL: consistencia implementada y validada en materiales, agente, intentos, reversiones y recursos requeridos. Clasificación/presencia restantes BLOQUEADAS POR COORDINACIÓN con H07/H10. |
| H09 | BLOQUEADO POR COORDINACIÓN: servicio/ruta/audience/scope de Desafíos y directorio. |
| H10 | BLOQUEADO POR COORDINACIÓN: no editar V192–V197, backfill, defaults ni agregar migraciones. |
| H11 | RESUELTO Y VALIDADO: overlay workbench renderizado en off/shadow/on; smoke de reinicio en verde con login fixture y stack aislado. |
| H12 | DIFERIDO JUSTIFICADAMENTE: sin bloqueo frontend demostrado; respuesta pública conservada. |
| H13 | DIFERIDO JUSTIFICADAMENTE: bypass directo no necesario para acceso firmado vía fake-gateway. |
| H14 | RESUELTO Y VALIDADO por el verify integral definitivo sin filtros (ver abajo). |

## Evidencia focalizada

Antes de H01/H02: 8 IT, 7 fallos, incluidos HTTP 200/204 cruzados. H05 y
contradicción Kafka también reproducidos antes de corregir. Después: 198 unitarios
y 29 IT sin fallos; puente adicional: 39 unitarios y 4 IT sin fallos.
PostgreSQL/Flyway reales; Courses/Users simulados. Sin llamadas pagas.

Los archivos económicos A/B/C (#347) no tienen diferencias contra develop.
Sin cambios de conversión, ledger, reservas, deuda, cuotas o selección/failover.

El script test-compose-restart.ps1 fallaba con `no such service: gateway-mock`.
Se adaptó al login fixture y a compose.smoke.yaml; su resultado está más abajo.
No se modificó Compose base/server.

Sin push, PR, servidores, frontend, Taiga, credenciales, dependencias o migraciones.
No se afirma aislamiento universal en OFF ni cierre del rollout multi-organización.

## Resultado definitivo

Árbol final: esta rama sobre develop 2016a5331 (#361/#364 incorporadas; develop sin
avances posteriores y #345 abierta al 2026-10-30). Sin Maven ni Compose huérfanos
antes de la corrida.

- `./mvnw -B clean verify`, sin filtros: BUILD SUCCESS en 27:44 min (2026-10-30).
  - Unitarios: 9.408 en el reactor (app 9.280; providers y labs 128), 18 omitidos,
    cero fallos y cero errores.
  - IT: 1.852 (app 1.826; platform-fixtures 26), 30 omitidos, cero fallos y cero errores.
  - Checkstyle: 0 violaciones en todos los módulos. PMD: 0 violaciones.
  - jacoco:check: todos los umbrales cumplidos.
- Cobertura app: 95,82 % LINE (47.941/50.030) y 96,08 % INSTRUCTION (253.752/264.103).
- `git diff --check` (árbol y rama contra develop): correcto. `./mvnw jacoco:report`: correcto.
- Omisiones: condiciones existentes de modelos reales/perfiles de esquema y suites
  deshabilitadas en el baseline; no se agregó ninguna omisión.
- Umbral oficial, reglas, exclusiones y supresiones intactos.
- Después del verify solo cambian documentación y evidencia; el código es el verificado.

## Smoke de reinicio (H11)

`scripts/test-compose-restart.ps1` con `compose.yaml` + `compose.workbench.yaml` +
`compose.smoke.yaml`, proyecto descartable `llm-s1-restart-test`, puertos solo en
127.0.0.1 (50123 gateway, 50124 management), redes propias e internas para plataforma
y fixtures, AUTHZ_MODE/MULTI_ORG_MODE off y proveedor fake.

1. Empaquetado de fixtures y arranque con `--wait`: todos los contenedores healthy.
2. Login fixture `profesor` en fake-gateway; sin headers de identidad forjados.
3. Golden Set creado y caso de referencia (`reference_scores`/`score_justifications`) insertado.
4. `docker compose restart` y recuperación de salud.
5. El Golden Set y el mismo caso persisten tras el reinicio: EXITO CA3/CA6, exit 0.
6. `down --volumes --remove-orphans`: sin contenedores, volúmenes ni redes remanentes.

No acredita E2E desplegado ni el modo ON contra Users real.
