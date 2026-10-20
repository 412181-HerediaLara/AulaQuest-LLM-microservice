# Tutor — Unificación de avisos de guardarraíles e intención en idioma único

Fecha: 2026-10-20. Épica «EP-05 / G03 — Tutor Inteligente».
Alcance: resolución de la experiencia idiomática de guardarraíles del Tutor. Reversión de los avisos y marcadores bilingües (`es / en`) adoptados el 2026-10-15 en Capa 4 y Capa 6, unificando todas las capas de protección en un único idioma acorde al contexto de la interacción.
Estado: implementado y verificado en `fix/ep05-tutor-guardarrail-idioma-unico`.

## Qué cambia

1. **Reversión de avisos bilingües concatenados (`es / en`):**
   - Se reemplaza la concatenación con barra `" / "` (`Español / Inglés`) en la Capa 4 (`TutorIntent`, `TutorIntentGate`) y en la Capa 6 (`OutputAntiLeakGuard`).
   - El alumno ya no recibe mensajes duplicados en dos idiomas ante intervenciones del sistema.
2. **Determinación del idioma de respuesta:**
   - Todas las capas defensivas del Tutor (Capa 1 `InputGuard`, Capa 4 `TutorIntentGate`, Capa 6 `OutputAntiLeakGuard` y fallback por caída del proveedor en `TutorInteractionService`) resuelven su respuesta en **un único idioma** según el idioma normalizado de la interacción (`Accept-Language`, con fallback en `"es"`).
   - Cuando la cabecera indica inglés (`"en"`), los avisos de Capa 1, Capa 4 y Capa 6 se emiten íntegramente en inglés (`SAFE_REDIRECT_EN`, `noticeEn`, `SAFE_REPLACEMENT_EN`, `HIDDEN_CODE_EN`).
   - Cuando es español (o ausente/por defecto), se emiten íntegramente en español (`SAFE_REDIRECT_ES`, `noticeEs`, `SAFE_REPLACEMENT_ES`, `HIDDEN_CODE_ES`).
3. **Compatibilidad y retrocompatibilidad:**
   - Se preservan las constantes `OutputAntiLeakGuard.SAFE_REPLACEMENT` y `HIDDEN_CODE` (con valor en español por defecto) y la sobrecarga `OutputAntiLeakGuard.review(response, expectedSolution, riskLevel, studentMessage)` para no romper invocadores legacy ni dependencias externas.
   - Se preserva `InputGuard.SAFE_REDIRECT` bilingüe para consumidores fuera del pipeline del Tutor (como `RagAnswerReview` en RAG chat).
   - `TutorIntent.notice()` sin argumentos documenta explícitamente su retorno en español por retrocompatibilidad y remite a `notice(String language)`.

## Por qué

La decisión anterior del 15-10 (`2026-10-15-tutor-sintesis-cross-lingual.md`) introdujo textos bilingües concatenados bajo la hipótesis de que un alumno interactuando en inglés sobre una plataforma configurada en español se beneficiaría de leer ambos idiomas simultáneamente.

En las pruebas reales con usuarios y la validación en el servidor se constató que:
- Los mensajes bilingües (`Español / Inglés`) generaban fricción cognitiva, ruido visual y una percepción de respuesta defectuosa.
- En la Capa 6, insertar `[Código oculto: intentá escribirlo vos / Hidden code: try writing it yourself]` dentro de una respuesta fluida interrumpía severamente la lectura pedagógica.
- Localizar cada guardarraíl según el idioma resuelto del turno garantiza una experiencia limpia y consistente de extremo a extremo sin mezclar idiomas en el mismo globo de mensaje.

## Delimitación de equipo y no invasión

- **Sin cambios en contratos OpenAPI:** `Accept-Language` ya está incorporado en la especificación 3.19.0.
- **Sin cambios en base de datos:** sin migraciones SQL ni alteraciones en esquemas.
- **Sin impacto en RAG ni ingestión (EP-09):** el motor vectorial, la síntesis cross-lingual de fragmentos y las políticas de material permanecen intactos.

## Verificación

- `TutorIntentTest`: verificación de avisos en español e inglés sin separador bilingüe `" / "`.
- `TutorIntentLayerTest`: propagación de `request.language()` desde `TutorInteractionService` a `TutorIntentGate.decide(...)`, verificando que una solicitud en inglés reciba el aviso de Capa 4 en inglés.
- `OutputAntiLeakGuardCoverageTest`: resolución localizada de `safeReplacement(language)`, `hiddenCode(language)` y `review(..., language)`.
- `TutorInteractionServiceCoverageTest`: verificación de que una fuga o código en `high`/`medium` con `language = "en"` sea reemplazado u ocultado con el marcador en inglés.
- `./mvnw verify`, Checkstyle (0 violaciones), PMD (0 violaciones) y `jacoco:report`.
