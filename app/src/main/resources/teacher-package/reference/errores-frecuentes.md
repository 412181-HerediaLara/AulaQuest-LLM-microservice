# Errores frecuentes al validar el JSON de calibración

La plataforma revisa el archivo y devuelve una lista de **errores** (hay que corregirlos para cargarlo)
y de **avisos** (no bloquean la carga, pero conviene leerlos). Cada uno trae:

- `path`: dónde está el problema, con la ruta del campo. Por ejemplo, `/dimensions/1/weight` es el peso del segundo criterio (la primera es la `0`).
- `code`: el código corto del problema (lo de la tabla de abajo).
- `message`: la explicación en español.

> **Para la IA que acompaña al docente:** esta guía es para vos. Al docente no le muestres rutas, códigos ni nombres de
> campos: traducilos con la tabla de equivalencias de la guía principal ("el peso del segundo criterio", "a un criterio le
> faltan casos bajos") y decile qué corregir.

## Errores

| Código | Qué significa | Cómo corregirlo |
|--------|---------------|-----------------|
| `RUBRIC_BUNDLE_SCHEMA_UNSUPPORTED` | `schema_version` no es 1 ni 2. | Poné `"schema_version": 2`. |
| `REQUIRED` | Falta un campo obligatorio, por ejemplo `dimensions`, `golden_cases`, `name`, `weight` o `reference_scores`. También si a un criterio le faltan los niveles: cada criterio necesita `levels` con bajo, medio y alto, y cada nivel, `behavior` y `example`. | Agregá el campo con su valor. En la ruta, `levels` indica el criterio que lo necesita. |
| `INVALID_TYPE` | El valor es del tipo equivocado: un texto donde va un número, o una lista donde va un objeto. | Revisá las comillas: los números van sin comillas y los textos entre comillas. |
| `INVALID_VALUE` | El valor no está entre las opciones permitidas. Por ejemplo, `kind` distinto de `COURSE` o `CHALLENGE`, un rol distinto de `STUDENT` o `TUTOR`, o una clave con mayúsculas o espacios. | Usá exactamente uno de los valores admitidos y escribí las claves en minúsculas, con guion bajo. |
| `OUT_OF_RANGE` | Una cantidad o un número está fuera de rango. Por ejemplo, hay menos de 3 casos, más de 12, más de 10 criterios, o una nota mayor que 100. | Ajustá la cantidad o el número al rango indicado en el mensaje. |
| `TOO_LONG` | Un texto supera el largo máximo. | Acortá el texto (los turnos de la conversación admiten 2000 caracteres). |
| `BUNDLE_TARGET_MISMATCH` | El archivo es para otro destino que el que el docente eligió calibrar en la plataforma (otro desafío, o el curso completo contra un desafío elegido, o al revés). Manda lo elegido en la plataforma. | Descargá el paquete desde la calibración de lo que querés calibrar y armá el archivo de nuevo con su `contexto.json`; o elegí en la plataforma el destino de este archivo. El docente nunca escribe ids. |
| `CHALLENGE_ID_REQUIRED` | Con `"kind": "CHALLENGE"` falta el `challenge_id` y el docente no eligió un desafío en la plataforma. | Descargá el paquete desde la calibración del desafío y copiá el `challenge_id` de su `contexto.json`, o elegí el desafío en la plataforma al cargar el archivo (ahí se completa solo). |
| `CHALLENGE_ID_NOT_ALLOWED` | Con `"kind": "COURSE"` sobra el `challenge_id`. | Quitá `challenge_id` o cambiá `kind` a `CHALLENGE`. |
| `KEYS_DUPLICATED` | Dos criterios tienen la misma `key`. | Cambiá una de las claves para que sea única. |
| `KEYS_MISMATCH` | En un caso, las claves de `reference_scores` no son exactamente las claves de los criterios: faltan o sobran. | Poné una nota por cada criterio, con el mismo nombre de clave. |
| `ROLES_MISSING` | Una conversación no tiene turnos de `STUDENT` y de `TUTOR` a la vez. | Agregá al menos un turno de cada rol. |
| `LEVELS_MISSING` | Con 6 o más casos, a algún criterio le faltan casos de un nivel (bajo, medio o alto): hacen falta al menos 2 por nivel en cada criterio. | Agregá o ajustá casos hasta tener 2 bajos, 2 medios y 2 altos por criterio; el detalle dice qué criterio y qué nivel faltan. Armá la grilla del paso 5 (un caso por fila, un criterio por columna) y completá las celdas que faltan con casos mixtos. |
| `LEVELS_INCOMPLETE` | Con 3 a 5 casos, a algún criterio le faltan casos de un nivel. Es un aviso: no bloquea. | Llegá a 6 casos con 2 por nivel en cada criterio para que el set quede completo. |
| `LEVELS_NOT_ORDERED` | En los niveles de un criterio, las notas no van en orden creciente. | Hacé que se cumpla `low` < `medium` < `high`. |
| `SKILL_SHAPE` | Una skill tiene las dos formas a la vez (`key` y `name`/`markdown`) o ninguna. | Usá `{"key": "..."}` para una skill del catálogo, o `{"name": "...", "markdown": "..."}` para una propia, nunca las dos. |

## Avisos (no bloquean la carga)

| Código | Qué significa | Qué hacer |
|--------|---------------|-----------|
| `WEIGHTS_NORMALIZED` | Los pesos no suman 100. La plataforma los ajusta proporcionalmente y avisa. | Si querés controlar el resultado, hacé que sumen 100. |
| `SCORE_SOURCE_MISSING` | Un caso no indica de dónde sale cada nota. La plataforma las toma como puestas por el docente (`TEACHER`). | Agregá `score_source` con `TARGET` o `TEACHER` por cada clave. |
| `UNKNOWN_FIELD` | Hay un campo que la plataforma no usa. | Si es un error de escritura, corregilo; si no, se ignora sin problema. |
| `REFERENCE_SCORE_DEFAULTED` | Un nivel no trae nota de referencia (`reference_score`). La plataforma usa 25 para bajo, 60 para medio y 90 para alto. | Si querés otra nota, agregala en ese nivel. Si no, no hace falta hacer nada. |

## Un ejemplo completo

Si el validador responde:

```text
/dimensions/1/weight  INVALID_TYPE  Tiene que ser un número
```

significa que el peso del segundo criterio está escrito como texto, por ejemplo `"30"`. Quitá las
comillas: `"weight": 30`.
