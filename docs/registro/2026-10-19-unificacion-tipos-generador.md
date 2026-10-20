# 2026-10-19 · Unificación de tipos del generador con el banco de teóricos

**Qué cambió:** el generador usa los nombres del banco (`ItemType` de `tpi-theoristcal-challenge`).

| Antes | Ahora |
|---|---|
| `SINGLE_WORD` | `SHORT_ANSWER` |
| `ESSAY` | `OPEN_ANSWER` |

**Por qué:** un mismo tipo tenía dos nombres, y el front traducía entre ellos en `question-import.ts`.

**Plan completo:** [`../contracts/adendas/unificacion-tipos-generador.md`](../contracts/adendas/unificacion-tipos-generador.md).

## Repos afectados

- **LLM** (`LLM\tpi-llm`): contrato OpenAPI (versión 4.0.0, cambio mayor por ser breaking en el wire), enum `QuestionType`, prompt, lector de JSON, proveedor fake, store (lectura tolerante de borradores viejos), tests y labs del generador.
- **Front de teóricos** (`TP-PIV\2026-PIV-TPI-FE`): modelos del generador, formulario, tarjeta de borrador, reglas de revisión, importación al banco (ahora directa), traducciones y specs.
- **Back de teóricos** (`TP-PIV\tpi-theoristcal-challenge`): sin cambios. Ya tenía `SHORT_ANSWER` y `OPEN_ANSWER`.

## Qué tiene que saber el equipo

- **Breaking change en el wire:** un pedido con `type_percent` que use `single_word` o `essay` responde 400. El front y el LLM tienen que desplegarse juntos.
- **Borradores guardados con los nombres viejos:** siguen siendo legibles. El store los traduce al leer (`storedType` en `JdbcGenerationDraftStore`). No se migró ni se borró nada. Ese mapeo se retira cuando no queden filas con `SINGLE_WORD` o `ESSAY`.
- **Contrato de equipo:** [`../contracts/equipos/tema-04-desafios-teoricos.md`](../contracts/equipos/tema-04-desafios-teoricos.md) y la adenda [`snake-case-wire.md`](../contracts/adendas/snake-case-wire.md) (§5 y §7) están actualizados. La adenda decía que los enums no cambiaban; ahora lo dice con esta excepción.

## Deuda que quedó afuera a propósito

- Nombres internos de Java: las clases `QuestionAnswer.SingleWord` y `QuestionAnswer.Essay` y las constantes `DEFAULT_SINGLE_WORD_MAX_CHARS` y `DEFAULT_ESSAY_ANSWER_*`.
- Claves de configuración `single-word-max-chars` y `essay-answer-*`, por compatibilidad de variables de entorno.
- Claves de mensajes de validación del front (`validation.singleWord`, `validation.essay`).
- Docs históricos (`docs/registro/2026-10-03-*` y los de EP-11): describen lo decidido en su momento y no se reescriben.
