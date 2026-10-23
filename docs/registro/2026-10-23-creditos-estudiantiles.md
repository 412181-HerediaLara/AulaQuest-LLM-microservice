# 2026-10-23 — Créditos derivados del ledger canónico

## Antes y motivo

Las APIs financieras existentes muestran USD. Producto/Facu confirmó en esta conversación que la nueva pantalla estudiantil debe usar Créditos, no dinero ni un supuesto saldo de tokens. Esta fuente es el pedido explícito de implementación; no se atribuye un acta o aprobación institucional no disponible.

## Decisión vigente

- Nombre Créditos; unidad CREDITS; política inmutable CREDITS_V1.
- 1 USD = 100.000 créditos, sin margen ni equivalencia con tokens físicos.
- Única fuente financiera: ledger USD actual. Conversión decimal exacta de lectura; sin wallet, persistencia de créditos, nuevas tarifas ni migraciones.
- Agregar antes de convertir. Disponibles FLOOR incluso negativos; componentes/movimientos DOWN; deuda y déficit positivos CEILING. Exacto con tres decimales, strings.
- Mantener las políticas de Facu, keys personales #265, exclusiones institucionales, reservas, ajustes, deuda y admisión.
- STUDENT propio sin USD; ADMIN con equivalencias y evidencia persistida. La ampliación posterior autorizada en esta misma sesión incorpora PROFESSOR: créditos, USD y actividad física de sus cohortes, independientemente del dueño de la key. Conserva rutas monetarias y no abre las ADMIN.
- APIs monetarias antiguas conservadas por compatibilidad. Frontend nuevo no debe utilizarlas para la pantalla estudiantil.
- No inventar cargos ni liberaciones históricos; null y cobertura cuando no hay evidencia.

Implementación en rama feature/s03/llm-s03-creditos-estudiantes desde develop 45695fc7f2a2afca4cc43e2ec3a39fe121c16dee. OpenAPI 4.14.0 aditivo; Flyway sigue V180. Implementado no equivale a mergeado, desplegado o E2E probado.

## Contratos, límites y evidencia

[Contrato](../contracts/equipos/creditos-estudiantes.md), [handoff](../contracts/equipos/handoff-integracion-creditos.md) y [OpenAPI](../contracts/llm-service.openapi.yaml) detallan DTO, seguridad, signos, snapshots y paginación.

Regresiones reutilizan EconomicLedgerIT, CreditConsumptionControllerIT y tests de política, mapeo, cursor y contratos. La evidencia definitiva del gate se registra separadamente en la matriz EP-02, sin atribuir resultados de incrementos previos a este código.

## Corrección de revisión PR #286

La [observación de revisión](https://github.com/2026-P4-BE/tpi-llm/pull/286#issuecomment-6370296730)
identificó una lectura ADMIN de política sin auditoría. La corrección agrega
`AI_CREDIT_POLICY_VIEWED` sobre `ai-credit-policy`, con identidad estable por versión e identidad
y correlación del solicitante. Se registra antes de devolver la política; si falla, responde
503 sin exponerla. No cambia la conversión, el DTO, los permisos ni la contabilidad.

La regresión HTTP comprueba auditoría persistida en PostgreSQL y rechazo sin datos ante fallo,
y el recorrido M2M incluye ahora la política entre las lecturas auditadas. La evidencia nueva
debe distinguirse del gate anterior registrado para `479f96d1d`.

## Preparación Taiga — sin escrituras

Skill taiga-backlog aplicada. Consulta focal de #170 y US #7903, #9839 y #9842; deduplicación de las seis tareas de #7903 y búsqueda de créditos. La tarea #7880 alude a saldo vivo del proveedor: no es este entregable. No hay herramienta de creación expuesta. No se crearon tareas, comentarios ni estados.

| Tipo/ref | Estado leído | Versión | Responsable | Acción propuesta |
|---|---|---:|---:|---|
| Tarea #7914 | In progress | 3 | 855555 | Mantener: entregar matriz y decisión de Producto; la firma exigida no consta |
| Tarea #7918 | In progress | 4 | 855555 | Adjuntar evidencia de tests tras gate; revisar criterios completos de admisión antes de proponer Ready for test |
| Tarea #7919 | In progress | 3 | 855555 | Añadir enlaces y distinguir lectura200 de invocación429; aceptación de consumidores pendiente |

Las transiciones/comentarios requieren aprobación de filas y lectura de versión inmediata antes de escribir. No cerrar nada antes de merge y criterios completos; este incremento no demuestra por sí solo toda #7903.

### Ficha única propuesta, no creada

Título: G03 — Proyectar Créditos propios y transparencia administrativa desde el ledger.

Responsable propuesto: Francisco Tejerina Ridder, 855555. Estado propuesto: In progress mientras se desarrolla; Ready for test únicamente tras validación completa.

Entregable: seis GET STUDENT/ADMIN y cuatro GET docentes aditivos, CREDITS_V1 centralizado, proyecciones por rol, historial y detalle físico con cobertura; contrato y handoff. Criterios: mismo crédito ADMIN/PROFESSOR/STUDENT, sin USD en STUDENT, sin doble cargo, GET sin escritura, aislamiento, auditoría fail-closed, tests PostgreSQL/contrato y gate vigente. La ampliación docente no requiere otra tarea artificial para cada pantalla.

Padre candidato: #7903 (consulta y explicación del saldo que determina admisión), con **encaje de alcance pendiente**: su texto histórico dice “sin endpoint nuevo” y no cubre íntegramente transparencia ADMIN. No añadir artificialmente la tarea ni reabrir #9839/#9842 Done. Antes de crear, confirmar extensión de una US existente o aprobar una US propia; no se inventa ID. No hace falta resolverlo para completar el código autorizado.

Fuentes: decisión explícita de esta sesión y contrato versionado. Sin modificaciones a requisitos oficiales ni tareas de terceros.
