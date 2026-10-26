# Tutor — idioma de la respuesta resuelto por el servicio

Fecha: 2026-10-26. Épica «EP-05 / G03 — Tutor Inteligente».
Complementa [`2026-10-20-tutor-guardarrailes-idioma-unico.md`](2026-10-20-tutor-guardarrailes-idioma-unico.md):
aquel registro cubre los avisos fijos; este cubre la respuesta que genera el modelo.

## Problema observado en producción

Prueba en vivo en el server 2 (`develop-946fe97`, modelo `openai/gpt-oss-120b`, 26/10): con
`Accept-Language: en`, **4 de 5 preguntas en inglés recibieron la respuesta en español**, y una
consulta de solo código también. El prompt renderizado sí traía la regla 6 («responde en el idioma
del alumno») e `IDIOMA DE LA PLATAFORMA: en`. El modelo la ignoraba porque todo el prompt está en
español. Los avisos fijos (capa 1) sí salían en el idioma correcto.

Los tests existentes no lo detectaban: reemplazan el modelo y solo comprueban que el prompt contenga
la regla.

## Qué cambia

- `domain/tutor/ResponseLanguage` decide el idioma de la respuesta (`es`, `en` o `pt`) contando
  palabras funcionales exclusivas de cada idioma en el mensaje del alumno. No cuenta el código
  (bloques, código en línea y tokens con `;{}=()[]<>`), el texto entre comillas ni las trazas y
  mensajes de excepción: un alumno que escribe en español y pega un error en inglés sigue
  recibiendo la respuesta en español.
- Si el mensaje no alcanza para decidir (solo código, «ok?», empate), sigue el idioma de los
  mensajes anteriores del alumno en la conversación y, si tampoco alcanza, el de la plataforma.
- `user-v1.txt` y `user-v2.txt` terminan con `{idioma_respuesta}`: una orden escrita **en el idioma
  de destino** («Write your entire answer in English, even though these instructions are
  written in Spanish.»), como última línea del prompt.

## Qué no cambia

- Sin cambios de contrato OpenAPI/AsyncAPI ni de base de datos.
- `Accept-Language` sigue normalizándose a `es`/`en`; los avisos fijos siguen en esos dos idiomas.
- `prompt_version` sigue en `v1`/`v2`: se expone en `MessageResponse` y distingue turnos con o sin
  material; versionar el contenido queda para una decisión aparte.

## Verificación

- `ResponseLanguageTest` y `TutorPromptResponseLanguageTest`, más las suites existentes del tutor.
- Pendiente: repetir la prueba en vivo en el server 2 una vez desplegado.

## Revisión complementaria de la PR #344

- Se excluyen `from`, `where`, `get` y `using`: un token SQL o de código sin otras marcas no
  debe imponer inglés sobre la plataforma o el historial del alumno.
- Se excluyen `dos`, `pelo` y `pela` del conjunto portugués porque también aparecen en español.
- La orden inglesa solo afirma que las instrucciones están en español; no atribuye ese idioma
  a la plataforma, que puede estar en `en`.
- No se descartan todas las palabras en mayúsculas: las preguntas legítimas en inglés también
  pueden estar escritas así. El detector sigue siendo insensible a mayúsculas y acotado a 2000
  caracteres. Palabras como `and`, `or`, `not` o `is` continúan siendo evidencia de inglés y
  también pueden aparecer en SQL sin delimitadores: la heurística conserva ese límite conocido.
- Cuando quitar una marca deja una consulta sin evidencia suficiente, se conserva el fallback
  al historial y luego a la plataforma. No se agrega una dependencia de detección de idioma.
- La decisión de versionar el contenido de los prompts sigue pendiente como se indicó arriba;
  no se cambia `prompt_version` ni se amplían los contratos en esta corrección.
- La validación con el modelo real en server 2 requiere el despliegue posterior: inglés, español,
  portugués y solo código. Las pruebas locales del prompt no certifican ese comportamiento del modelo.
