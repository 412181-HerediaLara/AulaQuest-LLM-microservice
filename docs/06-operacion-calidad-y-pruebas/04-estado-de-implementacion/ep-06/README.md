# EP-06 · Evaluación, score y auditoría académica — estado

> Actualizado al 2026-10-10. El diagnóstico inicial del 2026-09-12 («no iniciado») es histórico:
> el evaluador y sus flujos ya existen. El detalle vigente y los límites están en los documentos
> de este índice. Se distingue lo integrado de lo verificado en una feature; este archivo no
> cambia estados de Taiga ni acredita implementación de otros equipos.

## Índice

| Ítem | Estado | Nota en una línea |
|---|---|---|
| [evaluacion-y-apelacion](evaluacion-y-apelacion.md) | 🟡 Construido en su mayor parte | Evaluación, persistencia, publicación, diferidos, lectura y apelación implementados; quedan conformidades e integración externa según el documento |
| [seguridad-de-la-transcripcion](seguridad-de-la-transcripcion.md) | 🟡 Pendiente de integración de #5008 | Saneamiento, guarda de salida, límite de reintentos, marcas docentes y dead-letter redactada implementados; #5008 agrega validación de correlación, claves seguras y regresiones verificadas en `feature/evaluador-regresion-seguridad` (`a957b988`) |
| [bloqueo-de-cierre-de-curso](bloqueo-de-cierre-de-curso.md) | 🟡 Parcial | Consulta de pendientes implementada en `llm-service` (tareas #5017, #5019, #5020); pendientes el acuerdo (#5018) y la integración y el bloqueo en Cursos |

## Resumen

El evaluador consume `ATTEMPT_CLOSED`, calcula y publica resultados, y reintenta los diferidos.
Las señales de manipulación son informativas y las protecciones de #5008 no cambian el puntaje.
El [documento de seguridad](seguridad-de-la-transcripcion.md#evidencia-del-gate--2026-10-10)
registra el gate aprobado, las pruebas focalizadas, la cobertura y los controles adicionales
todavía no ejecutados. La documentación no reemplaza la revisión del PR ni la confirmación de CI.

El acuerdo con Cursos (#5018) y su implementación del
[bloqueo de cierre](bloqueo-de-cierre-de-curso.md) están pendientes. Mientras tanto, el evaluador
sigue funcionando con las integraciones existentes, pero no se garantiza que Cursos impida
cerrar una cohorte con resultados pendientes.
