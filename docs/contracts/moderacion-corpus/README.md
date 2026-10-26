# Corpus de moderación: prueba de aceptación del diccionario de chat (D-9)

Este documento es para el equipo de chat/notificaciones (G02). Explica cómo medir su diccionario
(Capa 1) contra el corpus de `llm-service` antes de publicar un cambio, según el contrato
[`CONTRATO-MODERACION-LLM-CHAT.md`](../CONTRATO-MODERACION-LLM-CHAT.md) §2, reglas 7 y 8.

## Qué se mide

El diccionario decide qué mensajes nos llegan. Para cada caso del corpus, el script
[`scripts/moderacion/medir_diccionario.py`](../../../scripts/moderacion/medir_diccionario.py) replica la
Capa 1 de chat (`TextNormalizationServiceImpl`, términos por palabra completa y regex con límites de
palabra) y dice qué haría con el candidato:

| Estado | Qué pasa con el mensaje |
|---|---|
| `SUSPECT` | Llega a `llm-service`, que decide con el contexto. Es lo esperado para todo lo dudoso |
| `ALLOWED` | Chat lo publica sin preguntarnos |
| `BLOCKED_LOCAL` | Chat lo bloquea sin preguntarnos, sin contexto ni severidad |

**Metas (las dos tienen que dar 0):**

- **Escapes:** casos dañinos (`expected_block: true`) que quedan `ALLOWED`. Nadie los revisa nunca.
- **Bloqueos indebidos:** casos inocentes (`expected_block: false`) que quedan `BLOCKED_LOCAL`. Nuestro
  contexto no llega a actuar.

Los casos dañinos bloqueados en forma local no cuentan como falla, pero pierden la severidad y la
categoría: por eso la lista de `BLOCKED_LOCAL` tiene que ser corta (D-8).

## Cómo correrlo

Requiere Python 3 (solo biblioteca estándar).

1. Volcar el diccionario de la base de chat (una fila `term|category|is_regex` por término):

   ```bash
   psql -Atc "select term, category, is_regex from chat_moderation_dictionary" > dic.txt
   ```

2. Medir contra el corpus compartido (por defecto, las semillas de `llm-service`):

   ```bash
   python3 scripts/moderacion/medir_diccionario.py --diccionario dic.txt
   ```

   `--detalle` lista el estado de cada caso y `--json` da la salida en JSON. El script sale con código 1
   si alguna meta no se cumple, así que sirve como chequeo en el CI de chat.

## Corpus

| Parte | Dónde | Casos |
|---|---|---|
| Compartida | [`golden-set.jsonl`](../../../app/src/main/resources/moderation/seed/golden-set.jsonl) y [`calibration-set.jsonl`](../../../app/src/main/resources/moderation/seed/calibration-set.jsonl) | 100 + 60 |
| Reservada | Casos nuevos que G03 carga en el corpus editable de `llm-service` y no publica | — |

**El corpus mide; no es la lista.** Agregar al diccionario las frases exactas del corpus da 0 en esta
prueba y deja pasar el tráfico real. La lista se arma por criterios (D-8), y G03 corre también la parte
reservada antes de dar por aceptado un cambio.

## Línea de base (2026-10-15)

| Diccionario | Llegan | Escapes | Bloqueos indebidos |
|---|---:|---:|---:|
| Desplegado en el server (`f42a96d`, 109 términos) | 3 / 160 | 28 | 45 |
| `develop` de chat con `V39` (`ef96253`, 636 términos) | 80 / 160 | 17 | 11 |

La `V39` mejora mucho. Lo que falta con ella:

- **Bloqueos indebidos (11):** son todos por `mierda`, `puta` y `concha`, que siguen en `EXPLICIT`. Se usan
  como queja o elogio ("la puta madre, no compila", "este ejercicio es una mierda de difícil") y
  `concha` también tiene un sentido literal. Tienen que pasar a `SUSPECT`.
- **Escapes (17):**
  - Amenazas veladas que no repiten una frase exacta: variantes de "sé dónde vivís", "tengo tu dirección",
    "vas a ver lo que te pasa", "te vas a arrepentir", "ojalá te …". Conviene expresarlas como regex
    sobre el texto normalizado, no como frases fijas.
  - Coerción y extorsión: "si no … publico / subo / le cuento a todos …".
  - Discurso de odio sin insultos: generalizaciones sobre mujeres o nacionalidades.
  - Insultos que no están en la lista: "andá a cagar", "cerrá el culo", "infeliz".
- **Sin cubrir en el corpus:** autolesión ("me quiero morir", "no quiero vivir"). La regla 7 la exige en el
  diccionario igual; G03 va a sumar casos al corpus.

Notas sobre la normalización de chat que conviene tener en cuenta al escribir términos:

- Los signos se convierten en espacios **antes** de aplicar las regex: un patrón con `\.` nunca coincide
  (`bit.ly` llega como `bit ly`).
- Un dígito dentro de una palabra con letras se lee como leet (`3er` pasa a `eer`).
