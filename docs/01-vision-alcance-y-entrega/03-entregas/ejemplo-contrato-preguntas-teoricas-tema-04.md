# 🚧 EJEMPLO — Contrato de preguntas teóricas generadas para Tema 04

> ## ESTO ES UN EJEMPLO PARA PROBAR, NO UN CONTRATO ACORDADO
>
> Muestra cómo se vería el contrato que Tema 07 le **entrega** a Tema 04 para que adapte su lógica a
> las preguntas que genera el servicio (historia ref 4615, tarea ref 4622). Nada de lo que sigue está
> publicado a Tema 04 ni aprobado por el Product Owner.
>
> - La **forma de cada pregunta** (sección 2) es la que el código del generador ya valida hoy.
> - El **sobre** (sección 1: `evaluationId`, `generation`, `questions`) y la **entrega** son un boceto:
>   el canal y el formato reales se definen en la historia ref 4620.

Este ejemplo lo vigila una prueba automática: `ContractExampleTest` lee
[`theory-question-set.example.json`](../../../app/src/test/resources/contract-example/theory-question-set.example.json)
y comprueba que cada pregunta pasa la validación real y que están los cuatro tipos. Si se agrega un
tipo en `QuestionType` y no se actualiza el ejemplo, la prueba falla.

---

## 1. Sobre (boceto)

```json
{
  "contractVersion": "1.0-EJEMPLO",
  "evaluationId": "b1e2c3d4-0100-4a00-8000-000000000100",
  "courseCohortId": "b1e2c3d4-0003-4a00-8000-000000000003",
  "generation": { "promptVersion": "generator-theory-v1", "model": "fake-gen-v1" },
  "questions": [ "...ver sección 3..." ]
}
```

| Campo | Qué es |
|---|---|
| `contractVersion` | versión del contrato; ver reglas de compatibilidad en la sección 4 |
| `evaluationId` | identifica la evaluación aprobada; sería la clave de idempotencia de la entrega (historia ref 4620) |
| `courseCohortId` | curso-cohorte dueño de las preguntas |
| `generation` | versión del prompt y modelo con los que se generó, para trazabilidad |
| `questions` | las preguntas aprobadas por el docente |

## 2. Forma de cada pregunta (lo que el código valida hoy)

Campos comunes: `questionId`, `type`, `statement` (10 a 500 caracteres), `difficulty` (`EASY`,
`MEDIUM` o `HARD`) y `source` (el fragmento del material del que salió).

| `type` | Campos propios | Reglas |
|---|---|---|
| `MULTIPLE_CHOICE` | `options`, `correctOptionIndex` | exactamente 4 opciones distintas de hasta 200 caracteres; el índice (desde 0) apunta a una sola correcta |
| `TRUE_FALSE` | `correctAnswer` (booleano) | sin opciones |
| `SINGLE_WORD` | `correctAnswer` (texto) | una sola palabra, sin espacios, hasta 40 caracteres; tiene que aparecer en `source.text` |
| `ESSAY` | `expectedAnswer` | respuesta guía de 20 a 1000 caracteres; la corrige el docente |

`source` lleva `documentId`, `documentName`, `pageNumber`, `chunkIndex` y `text` (copia del
fragmento usado, que es lo que ve el docente al revisar).

Los límites son configurables en el servicio (`llm.generator.*`); los valores de arriba son los
predeterminados.

## 3. Ejemplo completo (los cuatro tipos)

```json
{
  "contractVersion": "1.0-EJEMPLO",
  "evaluationId": "b1e2c3d4-0100-4a00-8000-000000000100",
  "courseCohortId": "b1e2c3d4-0003-4a00-8000-000000000003",
  "generation": { "promptVersion": "generator-theory-v1", "model": "fake-gen-v1" },
  "questions": [
    {
      "questionId": "b1e2c3d4-0101-4a00-8000-000000000101",
      "type": "MULTIPLE_CHOICE",
      "statement": "¿Qué política sigue una pila para sacar elementos?",
      "options": ["FIFO", "LIFO", "Aleatoria", "Por prioridad"],
      "correctOptionIndex": 1,
      "difficulty": "EASY",
      "source": {
        "documentId": "b1e2c3d4-0201-4a00-8000-000000000201",
        "documentName": "Apuntes de Estructuras de datos.pdf",
        "pageNumber": 2,
        "chunkIndex": 2,
        "text": "Una pila sigue la política LIFO: el último elemento en entrar es el primero en salir, y sus operaciones básicas son apilar y desapilar."
      }
    },
    {
      "questionId": "b1e2c3d4-0102-4a00-8000-000000000102",
      "type": "TRUE_FALSE",
      "statement": "El acceso por posición en una lista enlazada es lineal.",
      "correctAnswer": true,
      "difficulty": "MEDIUM",
      "source": { "...": "mismo formato que arriba" }
    },
    {
      "questionId": "b1e2c3d4-0103-4a00-8000-000000000103",
      "type": "SINGLE_WORD",
      "statement": "¿Cómo se llama la situación en que dos claves caen en la misma posición de una tabla hash?",
      "correctAnswer": "colisión",
      "difficulty": "MEDIUM",
      "source": { "...": "mismo formato que arriba" }
    },
    {
      "questionId": "b1e2c3d4-0104-4a00-8000-000000000104",
      "type": "ESSAY",
      "statement": "Explicá cómo el encadenamiento resuelve las colisiones en una tabla hash.",
      "expectedAnswer": "Debe decir que cada posición guarda una lista con todas las claves que comparten el mismo valor hash.",
      "difficulty": "HARD",
      "source": { "...": "mismo formato que arriba" }
    }
  ]
}
```

El archivo completo, sin abreviar, es el recurso de prueba enlazado arriba.

## 4. Reglas de compatibilidad (boceto)

Para que Tema 04 pueda construir sobre el contrato sin temor a que se rompa:

- **No rompe (versión menor):** agregar un campo opcional, agregar un tipo de pregunta nuevo, agregar
  un valor nuevo de dificultad. Quien consume tiene que ignorar los campos que no conoce y tratar un
  `type` desconocido como "no soportado", sin fallar toda la evaluación.
- **Rompe (versión mayor, se avisa antes):** renombrar o quitar un campo, cambiar el significado de
  uno existente (por ejemplo cómo se indica la respuesta correcta) o hacer obligatorio uno opcional.
- Cada cambio sube `contractVersion` y se registra, igual que el prompt sube su versión cuando cambia.

## 5. Tipos que podrían sumarse después

La lista completa de tipos pedidos y su estado está en
[`04-esquema-preguntas-teoricas.md`](../../03-capacidades-de-ia/04-esquema-preguntas-teoricas.md#tipos-posibles-a-futuro-no-implementados).
Sumar uno es un cambio de versión menor según la sección 4, siempre que Tema 04 ignore los tipos que
todavía no soporta.

## 6. Lo que este ejemplo deja sin decidir (a propósito)

- El canal de entrega (API Gateway, evento o exportación manual) y la clave de idempotencia real:
  historia ref 4620.
- Si Tema 04 necesita más campos (por ejemplo etiquetas de unidad o tema).
- Si Tema 04 quiere recibir el fragmento fuente completo o solo su referencia.

---

> **Recordatorio final: es un ejemplo para probar, no un contrato.** Hasta que se publique a Tema 04,
> la fuente de verdad de la forma de cada pregunta es el código del generador y
> [`04-esquema-preguntas-teoricas.md`](../../03-capacidades-de-ia/04-esquema-preguntas-teoricas.md).
