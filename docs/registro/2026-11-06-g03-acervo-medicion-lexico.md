# G03 — Acervo de medición del corrector sin IA

Fecha del registro: 2026-11-06. Épica G03 "Corrector de preguntas abiertas teóricas".

> **Decidido el 2026-11-06 por el responsable de LLM (Tema 07).** Solo tests y recursos de test: no cambia el
> comportamiento del servicio, el contrato ni la base.

## Decisión anterior

El [set sintético del 2026-10-24](2026-10-24-g03-t2-set-sintetico.md) mide sobre todo el camino con IA. Del camino
sin IA informa solo el acuerdo en `correct`, con 6 tipos de respuesta y solo en español. Además arma los términos
sin el enunciado, distinto de producción (`statement-terms-first: true`).

## Motivo

Se planea mejorar el léxico por pasos: términos clave, idioma, raíces, términos de varias palabras, peso y
negación, y búsqueda del material. Cada paso tiene que mostrar que mejora y que no rompe lo que ya funciona. No hay
respuestas reales de alumnos para medirlo, así que se mide con un set sintético.

## Qué se decidió

1. **Un acervo léxico** en `app/src/test/resources/open-answer/lexical/`: 6 temas en español, inglés y portugués
   (18 preguntas) y 10 tipos de respuesta por pregunta (180 casos). Práctica (4 temas) y examen (2) separados.
   Detalle en su [README](../../app/src/test/resources/open-answer/lexical/README.md).
2. **Dos escenarios por caso:** con la respuesta modelo y solo con el material.
3. **Tres niveles** (correcta, parcial, incorrecta), y aparte los errores graves en los dos sentidos.
4. **Términos armados como en producción**, con el enunciado.
5. **Línea de base** (`baseline.json`): CI falla si un cambio baja el acuerdo o aprueba más incorrectas. Se
   actualiza en el mismo PR que mejora el léxico.

## Regla vigente

- Un cambio en `KeyTerms`, `CoverageCorrector` o lo que el corrector use para armar los términos no se mergea si
  empeora la línea de base.
- Si la mejora, el PR trae la línea de base nueva y la tabla del informe de antes y de después.
- El acervo no mide la búsqueda del material en el RAG: el material va escrito en cada pregunta.
- Los números sirven para comparar versiones del léxico, no como acierto con alumnos reales.

## Resultado de hoy (línea de base)

| Set | Escenario | Acuerdo | Incorrectas como correctas | Correctas como incorrectas |
|---|---|---|---|---|
| Práctica | Con respuesta modelo | 29 de 120 (24 %) | 0 | 19 |
| Práctica | Solo material | 25 de 120 (21 %) | 1 | 20 |
| Examen | Con respuesta modelo | 13 de 60 (22 %) | 0 | 11 |
| Examen | Solo material | 16 de 60 (27 %) | 1 | 11 |

**Hallazgos:**
- **Dilución.** Una respuesta que cubre todos los conceptos sale "parcial": solo 2 de 12 `correct_complete` de
  práctica salen correctas con la respuesta modelo. Ejemplo: observabilidad en español, 19 términos y 53 % de
  cobertura. Faltan palabras que no son conceptos, de la respuesta modelo ("capacidad", "partir", "apoya", "tres")
  y del material ("permite", "inferir", "observando", "diferencia").
- **Formas de las palabras, respuestas cortas y paráfrasis:** 0 % de acuerdo.
- **Negación:** ninguna negada sale incorrecta con la respuesta modelo; quedan como parciales.
- **Inglés y portugués:** acuerdo parecido al español porque hoy todo es bajo.

## Código

- `LexicalCorpus`, `LexicalCorpusReport`, `LexicalCorpusSeedFilesTest` y `LexicalCorpusReportTest` en
  `app/src/test/java/.../openanswer/corpus/`.
- `OpenAnswerCorpus.lines` pasa de privado a visible en el paquete, para reutilizar el lector JSON.

## Evidencia de prueba

`./mvnw -pl app -am test "-Dtest=LexicalCorpus*Test,OpenAnswerCorpus*Test"`: 27 tests verdes, con la línea de base
recién generada.
