# 🚧 EJEMPLO — Contrato de preguntas teóricas generadas para Tema 04

> ## ESTO ES UN EJEMPLO PARA PROBAR, NO UN CONTRATO ACORDADO
>
> Muestra cómo se vería el contrato que Tema 07 le **entrega** a Tema 04 para que adapte su lógica a
> las preguntas que genera el servicio (historia ref 4615, tarea ref 4622). Nada de lo que sigue está
> publicado a Tema 04 ni aprobado por el Product Owner.
>
> - La **forma de cada pregunta** (sección 2) es la que el código del generador ya valida hoy.
> - El **sobre** (sección 1: `evaluation_id`, `generation`, `questions`) y la **entrega** son un boceto:
>   el canal y el formato reales se definen en la historia ref 4620.
> - Las **claves del cable viajan en `snake_case`** (`course_cohort_id`, `question_id`); los valores de
>   enum (`MULTIPLE_CHOICE`, `EASY`…) no cambian. Es la misma forma que el recurso de prueba.

Este ejemplo lo vigila una prueba automática: `ContractExampleTest` lee
[`theory-question-set.example.json`](../../../app/src/test/resources/contract-example/theory-question-set.example.json)
y comprueba que cada pregunta pasa la validación real y que están todos los tipos de `QuestionType`. Si se agrega un
tipo en `QuestionType` y no se actualiza el ejemplo, la prueba falla.

---

## 1. Sobre (boceto)

```json
{
  "contract_version": "1.0-EJEMPLO",
  "evaluation_id": "b1e2c3d4-0100-4a00-8000-000000000100",
  "course_cohort_id": "b1e2c3d4-0003-4a00-8000-000000000003",
  "generation": { "prompt_version": "generator-theory-v3", "model": "fake-gen-v1" },
  "questions": [ "...ver sección 3..." ]
}
```

| Campo | Qué es |
|---|---|
| `contract_version` | versión del contrato; ver reglas de compatibilidad en la sección 4 |
| `evaluation_id` | identifica la evaluación aprobada; sería la clave de idempotencia de la entrega (historia ref 4620) |
| `course_cohort_id` | curso-cohorte dueño de las preguntas |
| `generation` | versión del prompt y modelo con los que se generó, para trazabilidad |
| `questions` | las preguntas aprobadas por el docente |

## 2. Forma de cada pregunta (lo que el código valida hoy)

Campos comunes: `question_id`, `type`, `statement` (10 a 500 caracteres), `difficulty` (`EASY`,
`MEDIUM` o `HARD`) y `source` (el fragmento del material del que salió).

| `type` | Campos propios | Reglas |
|---|---|---|
| `MULTIPLE_CHOICE` | `options`, `correct_option_index` | exactamente 4 opciones distintas de hasta 200 caracteres; el índice (desde 0) apunta a una sola correcta |
| `TRUE_FALSE` | `correct_answer` (booleano) | sin opciones |
| `SHORT_ANSWER` | `correct_answer` (texto) | una sola palabra, sin espacios, hasta 40 caracteres; tiene que aparecer en `source.text` |
| `OPEN_ANSWER` | `expected_answer` | respuesta guía de 20 a 1000 caracteres; la corrige el docente |
| `MATCHING` | `pairs` (lista de `{ left, right }`) | entre 2 y 8 pares; los elementos de cada lado, distintos entre sí |
| `ORDERING` | `ordered_items` | entre 3 y 8 elementos distintos, en el orden correcto |
| `MISSING_WORD` | `text`, `gaps` (lista de `{ options, correct_index }`) | un `___` en `text` por hueco; entre 1 y 5 huecos; entre 2 y 4 opciones distintas por hueco |
| `NUMERIC` | `expected_value`, `tolerance` (números) | `tolerance` mayor o igual a 0; `expected_value` tiene que aparecer en `source.text` (con coma o punto decimal) |
| `CLOZE` | `text`, `blanks` (lista de `{ type, points, ... }`) | un `___` en `text` por hueco; entre 2 y 5 huecos; cada hueco es `MULTIPLE_CHOICE`, `SHORT_ANSWER` o `NUMERIC`, con los campos y las reglas de ese tipo; `points` mayor que 0 (1 por defecto) |

`source` lleva `document_id`, `document_name`, `page_number`, `chunk_index` y `text` (copia del
fragmento usado, que es lo que ve el docente al revisar).

Los límites son configurables en el servicio (`llm.generator.*`); los valores de arriba son los
predeterminados.

## 3. Ejemplo completo (los nueve tipos)

```json
{
  "contract_version": "1.0-EJEMPLO",
  "evaluation_id": "b1e2c3d4-0100-4a00-8000-000000000100",
  "course_cohort_id": "b1e2c3d4-0003-4a00-8000-000000000003",
  "generation": { "prompt_version": "generator-theory-v3", "model": "fake-gen-v1" },
  "questions": [
    {
      "question_id": "b1e2c3d4-0101-4a00-8000-000000000101",
      "type": "MULTIPLE_CHOICE",
      "statement": "¿Qué política sigue una pila para sacar elementos?",
      "options": ["FIFO", "LIFO", "Aleatoria", "Por prioridad"],
      "correct_option_index": 1,
      "difficulty": "EASY",
      "source": {
        "document_id": "b1e2c3d4-0201-4a00-8000-000000000201",
        "document_name": "Apuntes de Estructuras de datos.pdf",
        "page_number": 2,
        "chunk_index": 2,
        "text": "Una pila sigue la política LIFO: el último elemento en entrar es el primero en salir, y sus operaciones básicas son apilar y desapilar."
      }
    },
    {
      "question_id": "b1e2c3d4-0102-4a00-8000-000000000102",
      "type": "TRUE_FALSE",
      "statement": "El acceso por posición en una lista enlazada es lineal.",
      "correct_answer": true,
      "difficulty": "MEDIUM",
      "source": { "...": "mismo formato que arriba" }
    },
    {
      "question_id": "b1e2c3d4-0103-4a00-8000-000000000103",
      "type": "SHORT_ANSWER",
      "statement": "¿Cómo se llama la situación en que dos claves caen en la misma posición de una tabla hash?",
      "correct_answer": "colisión",
      "difficulty": "MEDIUM",
      "source": { "...": "mismo formato que arriba" }
    },
    {
      "question_id": "b1e2c3d4-0104-4a00-8000-000000000104",
      "type": "OPEN_ANSWER",
      "statement": "Explicá cómo el encadenamiento resuelve las colisiones en una tabla hash.",
      "expected_answer": "Debe decir que cada posición guarda una lista con todas las claves que comparten el mismo valor hash.",
      "difficulty": "HARD",
      "source": { "...": "mismo formato que arriba" }
    },
    {
      "question_id": "b1e2c3d4-0105-4a00-8000-000000000105",
      "type": "MATCHING",
      "statement": "Uní cada estructura con la política o el acceso que la caracteriza.",
      "pairs": [
        { "left": "Pila", "right": "El último en entrar es el primero en salir" },
        { "left": "Cola", "right": "El primero en entrar es el primero en salir" },
        { "left": "Lista enlazada", "right": "Acceso por posición lineal" }
      ],
      "difficulty": "EASY",
      "source": { "...": "mismo formato que arriba" }
    },
    {
      "question_id": "b1e2c3d4-0106-4a00-8000-000000000106",
      "type": "ORDERING",
      "statement": "Ordená los pasos para insertar una clave en una tabla hash con encadenamiento.",
      "ordered_items": ["Calcular el valor hash de la clave", "Ubicar la posición que corresponde a ese valor", "Agregar la clave a la lista de esa posición"],
      "difficulty": "MEDIUM",
      "source": { "...": "mismo formato que arriba" }
    },
    {
      "question_id": "b1e2c3d4-0107-4a00-8000-000000000107",
      "type": "MISSING_WORD",
      "statement": "Completá con la operación que corresponde.",
      "text": "Las operaciones básicas de una pila son apilar y ___.",
      "gaps": [{ "options": ["desapilar", "encolar", "ordenar"], "correct_index": 0 }],
      "difficulty": "EASY",
      "source": { "...": "mismo formato que arriba" }
    },
    {
      "question_id": "b1e2c3d4-0108-4a00-8000-000000000108",
      "type": "NUMERIC",
      "statement": "¿Cuántos hijos tiene como máximo cada nodo de un árbol binario?",
      "expected_value": 2,
      "tolerance": 0,
      "difficulty": "EASY",
      "source": { "...": "mismo formato que arriba" }
    },
    {
      "question_id": "b1e2c3d4-0109-4a00-8000-000000000109",
      "type": "CLOZE",
      "statement": "Completá el texto sobre tablas hash.",
      "text": "Una tabla hash se ___ cuando el factor de carga supera ___; para resolver colisiones puede usar ___.",
      "blanks": [
        { "type": "SHORT_ANSWER", "points": 1, "correct_answer": "redimensiona" },
        { "type": "NUMERIC", "points": 1, "expected_value": 0.75, "tolerance": 0 },
        { "type": "MULTIPLE_CHOICE", "points": 1, "options": ["encadenamiento", "recursión", "ordenamiento", "herencia"], "correct_option_index": 0 }
      ],
      "difficulty": "MEDIUM",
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
- Cada cambio sube `contract_version` y se registra, igual que el prompt sube su versión cuando cambia.

## 5. Tipos que podrían sumarse después

La lista completa de tipos pedidos y su estado está en
[`04-esquema-preguntas-teoricas.md`](../../03-capacidades-de-ia/04-esquema-preguntas-teoricas.md#tipos-de-pregunta-implementados-y-posibles).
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
