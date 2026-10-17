# Prueba cruzada del diccionario con el código real de chat (D-9)

Es la misma medición que `scripts/moderacion/medir_diccionario.py`
(ver [`docs/contracts/moderacion-corpus/README.md`](../../../docs/contracts/moderacion-corpus/README.md)), pero
**compila las clases reales de la Capa 1 de chat** desde un checkout de `tpi-notifications` en lugar de replicarlas.
Sirve para dos cosas:

- correr la prueba en una máquina sin Python;
- confirmar que la réplica en Python sigue igual al código de chat. Al 2026-10-15 las dos dan el mismo resultado.

## Requisitos

- JDK 21.
- Las dependencias de `tpi-notifications` en `~/.m2` (alcanza con haber compilado ese repo una vez con `./mvnw`).
  Se puede usar otro repositorio con `M2_REPO=<ruta>`.

## Uso

```bash
scripts/moderacion/prueba-cruzada-java/correr.sh <ruta-a-tpi-notifications> [dir-salida]
```

- Toma de ese checkout las clases de `chat/moderation` (normalizador, Aho-Corasick y filtro léxico) y **todas las
  migraciones que tocan `chat_moderation_dictionary`**, en orden de versión: aplica los `INSERT … ON CONFLICT DO
  NOTHING`, los `UPDATE … SET category … WHERE term IN (…)` y los `DELETE … WHERE term IN (…)`.
- Corre el corpus compartido (`app/src/main/resources/moderation/seed/`, 160 casos) y la lista `probes.txt`.
- Deja en el directorio de salida (por defecto `salida/`):
  - `dictionary.tsv`: el diccionario resultante (`term`, `category`, `is_regex`);
  - `result.tsv`: un renglón por caso, con el estado (`ALLOWED`, `BLOCKED_LOCAL` o `SUSPECT`) y el término que
    coincidió.
- Imprime el resumen y **sale con código 1** si hay escapes o bloqueos indebidos (las dos metas de D-9 son 0).

Para probar una rama de notificaciones sin cambiar de rama, se puede extraer solo lo necesario:

```bash
mkdir /tmp/notif && git -C <tpi-notifications> archive <rama> \
  notificaciones/src/main/java/com/utn/socialnotifications/chat/moderation \
  notificaciones/src/main/resources/db/migration | tar -x -C /tmp/notif
scripts/moderacion/prueba-cruzada-java/correr.sh /tmp/notif
```

## Qué formato de migración entiende

El script no ejecuta SQL: lee las migraciones con expresiones regulares (`apply` en
`PruebaCruzadaDiccionario.java`). Solo entiende la forma que usan hoy las migraciones de chat:

- Cada sentencia termina en `;` y no hay `;` dentro de un término.
- Las filas del `INSERT INTO chat_moderation_dictionary` tienen la forma
  `(gen_random_uuid(), '<término>', 'EXPLICIT'|'SUSPECT', true|false` (las comillas simples se escriben `''`).
- Los cambios de categoría son `UPDATE chat_moderation_dictionary SET category = '…' … WHERE term IN ('…', …);`.
- Los borrados son `DELETE FROM chat_moderation_dictionary … term IN ('…', …);`.

Si una migración nueva usa otra forma (otro orden de columnas, `WHERE term = '…'`, un `ON CONFLICT DO UPDATE`), el
script **no avisa**: esos términos no se aplican y el resultado parece válido. Antes de confiar en una corrida con
migraciones nuevas, compará los `terms=` que imprime con la cantidad de términos que debería tener el diccionario.

## `probes.txt`

Mensajes de prueba propios, uno por línea, con el formato `tipo | mensaje` (insulto, odio, amenaza, coerción, acoso,
autolesión, integridad, inocente). No cuentan para las metas: sirven para ver rápido qué hace el diccionario con
mensajes típicos que no están en el corpus.

## Resultados de referencia

Los archivos de salida no se guardan en el repo: se regeneran con `correr.sh`. Corridas del 2026-10-15:

| Diccionario de chat | Llegan | Escapes | Bloqueos indebidos | HIGH bloqueados localmente |
|---|---:|---:|---:|---:|
| `main` (V23 + V37, 109 términos) | 3 | 28 | 45 | 4 |
| PR [2026-P4-BE/tpi-notifications#176](https://github.com/2026-P4-BE/tpi-notifications/pull/176) (V39, 636 términos) | 80 | 17 | 11 | 4 |

Coinciden con la línea de base de `medir_diccionario.py` en `docs/contracts/moderacion-corpus/README.md`.

El análisis completo está en
[`docs/registro/2026-10-15-moderacion-integracion.md`](../../../docs/registro/2026-10-15-moderacion-integracion.md).
