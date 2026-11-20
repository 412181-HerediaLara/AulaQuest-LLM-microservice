# Golden Set y calibración

**Entrada vigente:** [Recorrido de calibración y evaluación](00-recorrido-vigente.md). Los documentos enlazados a continuación contienen decisiones y planes históricos: no acreditan el comportamiento actual sin contrastarlos con el código. En particular, sus referencias al evaluador único y al mecanismo de overlays fueron superadas.


Leé los documentos en orden: primero el recorrido, luego la regla funcional y finalmente el modelo.

1. [Plan de revisión](01-plan-de-revision.md)
2. [Especificación funcional](02-especificacion-funcional.md)
3. [Modelo de dominio y transiciones](03-modelo-de-dominio-y-transiciones.md)
4. [Shadow del evaluador (E-31)](04-shadow-del-evaluador.md)

## Skills y calibración jerárquica

Directivas de Producto que se suman a 02 y 03, y que en el caso de la rúbrica jerárquica los
**contradicen y evolucionan** (ver nota de evolución en cada uno y el ADR-021). Fuente completa de
las 166 directivas (D-01 a D-166): [`plan-skills-calibracion.md`](plan-skills-calibracion.md) —
registro incremental de decisiones de Producto, distingue confirmadas de propuestas. Los documentos 05–09 son antecedentes de diseño; su implementación y vigencia deben verificarse contra el recorrido actual y el código. Para retomar la implementación, usar
[`prompt-agente-implementacion-skills-calibracion.md`](prompt-agente-implementacion-skills-calibracion.md)
(prompt listo para pegarle a un agente implementador, con el orden técnico y las reglas de alcance
del sprint).

Léelos en este orden si vas a tocar skills, subcalibración por desafío o rúbrica con subcriterios:

5. [Skills: catálogo y formato](05-skills-catalogo-y-formato.md) — formato, catálogo, visibilidad,
   versionado, favoritos, asociación a cursos, clonado y metadatos.
6. [Subcalibración jerárquica](06-subcalibracion-jerarquica.md) — antecedente deprecado: overlays, cascada y rebase fueron retirados.
7. [Rúbrica ponderada y subcriterios](07-rubrica-ponderada-y-subcriterios.md) — pesos por dimensión,
   subcriterios ponderables y Golden Set derivado. Requiere
   [ADR-021](../../00-gobierno-y-evolucion/adr/ADR-021-rubrica-jerarquica-dimensiones-extendidas-y-subcriterios-ponderables.md).
8. [Máquina de estados de corridas y activaciones](08-maquina-de-estados-corridas-y-activaciones.md) —
   `CalibrationRun`, `CalibrationActivation`, `CalibrationVerification` y reglas de concurrencia.
9. [Flujos de UI de calibración y gestión de skills](09-flujos-ui-calibracion-y-gestion-skills.md) —
   módulo de skills, formularios, borradores y autorización.

La seguridad y gobierno del contenido de skills (auditoría, confianza cero, publicación/archivado,
reglas de sanitización) vive en
[04 — Seguridad y gobierno de skills](../../04-seguridad-datos-y-cumplimiento/04-seguridad-y-gobierno-de-skills.md).

## Prompt detallado y golden set asistido

14. [Prompt detallado y golden set asistido](14-prompt-detallado-y-golden-set-asistido.md) — el docente recibe un
   prompt detallado y casos con notas sugeridas por la IA (en DRAFT), y aprueba el prompt por versión de rúbrica.

## Certificación de capacidades de deployment

[`15-certificacion-de-capacidades-de-deployment.md`](15-certificacion-de-capacidades-de-deployment.md) —
implementado (2026-10-22). Explica de dónde sale la ventana de contexto certificada que exige la
calibración por draft, el snapshot en `llm.model_deployments.capabilities`, el worker de
reconciliación y los `409` accionables cuando un proveedor no publica el dato.

## Plan de calibración real y activación (PAR14)

[`plan-calibracion-real-y-activacion-par14.md`](plan-calibracion-real-y-activacion-par14.md) —
**Plan histórico** (2026-09-10); contrastar con el [recorrido vigente](00-recorrido-vigente.md). Decisiones PAR14-01 a PAR14-07: umbral MAE≤5, tope de
error por caso, evidencia institucional+curso, autorización única y cifrado de API key. No sustituye
a 05-09 ni al ADR-021; léelo como propuesta a confirmar, no como regla vigente.

## Antecedente de anclas y prompts

El material concreto de anclas y prompts está preservado en
[`rubricas-prompts-borrador/`](../../08-preguntas-investigacion-y-sincronizaciones/04-investigacion-y-material/rubricas-prompts-borrador/).
Su archivo central se autodeclara **BORRADOR**: sirve como punto de partida para revisión docente,
pero no sustituye la especificación vigente ni publica una versión final de rúbrica o prompt.
