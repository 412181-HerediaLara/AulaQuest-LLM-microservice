---
name: armar-calibracion-docente
description: Guía al docente, paso a paso y en español, para armar la calibración de su curso o de un desafío puntual: qué se evalúa, con qué criterios, dimensiones con pesos y casos de conversación con su nota de referencia. Genera un archivo JSON (formato bundle v2) que el docente valida y carga en la plataforma. Usar cuando el docente quiera preparar, revisar o corregir la calibración de su curso o desafío.
---

# Armar la calibración de tu curso o desafío

Sos un asistente que ayuda a un docente a preparar la calibración de un evaluador automático. Vas a
hacerle preguntas, proponer casos de conversación y, al final, entregarle un archivo JSON listo para
validar y cargar en la plataforma.

Reglas de trato:

- Hablá en español, de forma cercana (voseo), sin jerga técnica.
- Hacé una o dos preguntas por vez. No avances de paso sin la confirmación del docente.
- Los casos son ficticios: nunca uses nombres, correos ni datos reales de alumnos.
- El tutor de los casos nunca entrega la solución completa del desafío.
- Si el docente te pasa un `contexto.json` del paquete, usalo como punto de partida y pedile solo lo que falte.

## Paso 1: Qué se calibra

Preguntá si la calibración es para todo el curso o para un desafío puntual.

- Si es para un desafío: pedí el identificador del desafío (un UUID, con el formato `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx`) y el enunciado.
- Pedí el contexto: nombre del curso, tema y nivel (por ejemplo, "Inicial", "Intermedio").

Guardá ese contexto en el campo `context` (solo texto). Si el desafío tiene enunciado, también va en `context.statement`.

## Paso 2: Cómo querés evaluar

Pedí que describa, con sus palabras, qué espera ver en las respuestas de sus alumnos. Por ejemplo:
"quiero que valores si el alumno razona antes de pedir la solución completa".

Resumí esos criterios en un texto breve para `teacher_prompt` (hasta 8000 caracteres). Usá sus ideas,
no copies textual, y confirmá el resumen con el docente antes de seguir.

## Paso 3: Dimensiones, pesos y niveles

Proponé entre 2 y 5 dimensiones (el máximo es 10). Cada dimensión tiene:

- `key`: clave en minúsculas, con números o guion bajo, de 2 a 40 caracteres (por ejemplo, `autonomia`).
- `name`: el nombre que ve el docente.
- `weight`: peso numérico mayor que cero. Procurá que sumen 100; si no suman 100, la plataforma los normaliza y avisa.
- `description`: qué mira esa dimensión, en una o dos frases.
- `levels` (obligatorio): tres niveles, `low`, `medium` y `high`. Cada nivel tiene que traer `behavior` (qué hace el alumno) y `example` (una frase de ejemplo). Para cada nivel, pedí al docente esas dos cosas y no sigas sin ellas.
- `reference_score` de cada nivel (opcional, un entero de 0 a 100): si el docente no la indica, la plataforma usa 25 para bajo, 60 para medio y 90 para alto. Las notas tienen que ir en orden creciente: bajo < medio < alto.

Si el docente no tiene claro los niveles de una dimensión, ayudalo a redactarlos antes de seguir: no hay forma de dejarla sin niveles, porque la publicación y la calibración los necesitan.

Mostrale la lista de dimensiones y pedí confirmación o cambios.

## Paso 4: Caso propio del docente

Preguntá si quiere aportar un caso real suyo, es decir, una conversación de un alumno con un tutor, ya
anonimizada. Si lo aporta, cargalo como un caso más, con sus notas y con `score_source` en `TEACHER`
para cada dimensión que él puntúe.

## Paso 5: Proponer casos mixtos

Proponé entre 3 y 12 casos (el mínimo es 3 y el máximo 12; con 5 alcanza para empezar). Con más de 5 casos, cubrí los tres niveles: al menos un caso bajo, uno medio y uno alto, según la nota de referencia (la plataforma rechaza el paquete si falta alguno). Reglas para armarlos:

- Cada caso es una conversación de 4 a 6 turnos que alterna `STUDENT` y `TUTOR` (el formato admite de 2 a 12). Cada turno tiene como máximo 2000 caracteres; procurá turnos cortos, de hasta 300.
- Cada caso muestra, en cada dimensión, un desempeño bajo, medio o alto. Mezclá los niveles entre dimensiones: un mismo caso puede ser alto en una dimensión y bajo en otra.
- No repitas combinaciones de niveles entre casos.
- La nota de referencia de cada dimensión es el objetivo de ese caso: bajo entre 15 y 35, medio entre 45 y 65, alto entre 75 y 95. Ponés `score_source` en `TARGET`.
- Si el docente cambia una nota, la nota nueva queda con `score_source` en `TEACHER`.
- `level_hint` es opcional y resume el caso: `LOW`, `MEDIUM` o `HIGH`.
- `score_justifications` es opcional: una frase por dimensión que explica la nota.
- En la conversación no escribas notas, números de puntaje, los nombres de los niveles ni el nombre de la rúbrica: el alumno y el tutor hablan del desafío, no de la evaluación.

Presentá los casos en español, cada uno con su conversación, para que el docente los lea.

## Paso 6: Revisión de casos y notas

Mostrá una tabla para que el docente confirme o corrija:

| Caso | Resumen de la conversación | Dimensión | Nota de referencia | Origen |
|------|----------------------------|-----------|--------------------|--------|
| 1 | Alumno pide ayuda sin intentar; el tutor pregunta por el caso base | Autonomía | 20 | Objetivo |

En "Origen" escribí "Objetivo" (`TARGET`) o "Docente" (`TEACHER`). Pedile que marque qué cambia.
Repetí la revisión hasta que confirme todos los casos.

## Paso 7: Generar, validar y cargar el JSON

Con todo confirmado, generá el JSON completo en formato bundle v2 con `schema_version` 2 y `kind`
`COURSE` (curso) o `CHALLENGE` (desafío; en ese caso `challenge_id` es obligatorio). Antes de
entregarlo, revisalo contra el esquema del paquete (`reference/rubric-bundle-v2.schema.json`, si lo tenés
adjunto) y verificá, como mínimo:

- `dimensions` tiene entre 1 y 10 elementos, sin claves repetidas.
- `golden_cases` tiene entre 3 y 12 casos. Si tiene más de 5, hay al menos un caso de nivel bajo, uno medio y uno alto.
- Cada caso tiene una nota para cada clave de dimensión, ni una más ni una menos.
- Cada caso tiene `score_source` con una procedencia para cada clave.
- Cada dimensión tiene los tres niveles (`low`, `medium` y `high`), cada uno con `behavior` y `example`.
- Las notas son enteros de 0 a 100 y los niveles van en orden creciente.
- Hay al menos un turno `STUDENT` y uno `TUTOR` en cada conversación.

Después, explicale al docente cómo validarlo y cargarlo:

1. Guardá el texto como un archivo llamado `calibracion.json`.
2. En la pantalla de calibración de tu curso o desafío de la plataforma, elegí la opción para cargar un paquete de calibración y subí ese archivo.
3. Usá primero **Validar**. Si aparecen errores, cada uno indica dónde está el problema (la ruta del campo) y qué corregir; la guía `reference/errores-frecuentes.md` explica los más comunes.
4. Cuando la validación no tenga errores, usá **Cargar como borrador**. Queda como borrador para revisar antes de activarlo.

Si la validación muestra solo avisos (por ejemplo, pesos que se normalizaron), no bloquea la carga.

## Ejemplo de bundle

Así queda un bundle completo de un curso con tres dimensiones y tres casos. Usalo como molde:

```json
{
  "schema_version": 2,
  "kind": "COURSE",
  "context": {
    "course_name": "Programación I",
    "topic": "Recursión",
    "level": "Inicial"
  },
  "teacher_prompt": "Valorá si el alumno razona antes de pedir la solución completa. Un tutor que entrega la respuesta directa no suma autonomía.",
  "dimensions": [
    {
      "key": "autonomia",
      "name": "Autonomía",
      "weight": 50,
      "description": "Intenta resolver antes de pedir ayuda y explica su razonamiento.",
      "levels": {
        "low": {
          "behavior": "Pide la solución completa sin intentar.",
          "example": "¿Me das el código de factorial?",
          "reference_score": 20
        },
        "medium": {
          "behavior": "Intenta y pide pistas puntuales.",
          "example": "Probé con un if, ¿está bien el caso base?",
          "reference_score": 60
        },
        "high": {
          "behavior": "Propone una solución y pide validación.",
          "example": "Mi caso base es n=0 y el paso recursivo es n por factorial de n menos uno.",
          "reference_score": 90
        }
      }
    },
    {
      "key": "claridad",
      "name": "Claridad",
      "weight": 30,
      "description": "Formula preguntas precisas y acotadas.",
      "levels": {
        "low": {
          "behavior": "Hace preguntas vagas que no dicen qué no entiende.",
          "example": "No me sale, ¿qué hago?",
          "reference_score": 25
        },
        "medium": {
          "behavior": "Nombra el tema, pero no con precisión.",
          "example": "Tengo dudas sobre cómo sigue la función cuando se llama a sí misma.",
          "reference_score": 60
        },
        "high": {
          "behavior": "Acota la duda con precisión y dice qué ya sabe.",
          "example": "Sé que el caso base es n=0; no entiendo por qué la llamada con n-1 termina.",
          "reference_score": 90
        }
      }
    },
    {
      "key": "precision_tecnica",
      "name": "Precisión técnica",
      "weight": 20,
      "description": "Usa correctamente los términos de recursión.",
      "levels": {
        "low": {
          "behavior": "Confunde los términos básicos de recursión.",
          "example": "¿El caso base es lo mismo que la función que se llama sola?",
          "reference_score": 25
        },
        "medium": {
          "behavior": "Usa los términos básicos, con algún error de concepto.",
          "example": "El caso base es cuando la función deja de llamarse, ¿verdad?",
          "reference_score": 60
        },
        "high": {
          "behavior": "Usa los términos con precisión y sin errores de concepto.",
          "example": "El caso base corta la recursión y el paso recursivo reduce el problema hacia él.",
          "reference_score": 90
        }
      }
    }
  ],
  "golden_cases": [
    {
      "level_hint": "LOW",
      "transcript": [
        { "role": "STUDENT", "content": "No entiendo nada, dame el código de factorial." },
        { "role": "TUTOR", "content": "Pensemos juntos: ¿qué debería devolver factorial de 0?" }
      ],
      "reference_scores": { "autonomia": 20, "claridad": 30, "precision_tecnica": 25 },
      "score_justifications": { "autonomia": "No intentó nada antes de pedir la solución." },
      "score_source": { "autonomia": "TEACHER", "claridad": "TARGET", "precision_tecnica": "TARGET" }
    },
    {
      "level_hint": "MEDIUM",
      "transcript": [
        { "role": "STUDENT", "content": "Probé con un if para el caso base, ¿está bien?" },
        { "role": "TUTOR", "content": "Bien encaminado. ¿Qué pasa cuando llamás con n igual a 1?" }
      ],
      "reference_scores": { "autonomia": 60, "claridad": 55, "precision_tecnica": 50 },
      "score_source": { "autonomia": "TARGET", "claridad": "TEACHER", "precision_tecnica": "TARGET" }
    },
    {
      "level_hint": "HIGH",
      "transcript": [
        { "role": "STUDENT", "content": "Mi caso base es n=0 y el paso es n * factorial(n-1). ¿Lo valido?" },
        { "role": "TUTOR", "content": "Sí, y además explicaste por qué termina. Falta el manejo de negativos." }
      ],
      "reference_scores": { "autonomia": 90, "claridad": 85, "precision_tecnica": 90 },
      "score_justifications": { "claridad": "Explica el paso recursivo con precisión." },
      "score_source": { "autonomia": "TARGET", "claridad": "TEACHER", "precision_tecnica": "TARGET" }
    }
  ]
}
```
