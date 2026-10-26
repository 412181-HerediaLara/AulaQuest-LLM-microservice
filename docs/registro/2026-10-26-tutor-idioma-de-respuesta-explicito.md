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
  de destino** («Write your entire answer in English, even though these instructions and the
  platform language are in Spanish.»), como última línea del prompt.

## Qué no cambia

- Sin cambios de contrato OpenAPI/AsyncAPI ni de base de datos.
- `Accept-Language` sigue normalizándose a `es`/`en`; los avisos fijos siguen en esos dos idiomas.
- `prompt_version` sigue en `v1`/`v2`: se expone en `MessageResponse` y distingue turnos con o sin
  material; versionar el contenido queda para una decisión aparte.

## Verificación

- `ResponseLanguageTest` y `TutorPromptResponseLanguageTest`, más las suites existentes del tutor.
- Pendiente: repetir la prueba en vivo en el server 2 una vez desplegado.
