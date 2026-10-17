# Tutor — soporte multilingüe de plataforma, mimetismo lingüístico y síntesis cross-lingual

Fecha: 2026-10-15. Épica «EP-05 / G03 — Tutor Inteligente».
Alcance: resolución de los Problemas 1, 2 y 3 de internacionalización del Tutor (`Accept-Language` de plataforma, mimetismo lingüístico con el mensaje del alumno y síntesis cross-lingual ante material del curso en otro idioma).
Estado: implementado y probado en `feature/ep05-tutor-i18n-multilingue`.

## Qué cambia

1. **Problema 1 — Idioma de plataforma (`Accept-Language`):**
   - `TutorInteractionController`: lectura opcional de la cabecera `Accept-Language` en `POST /api/llm/tutor/interactions`, con normalización segura (`normalizeLanguage`, tope de 256 caracteres, extracción de subtag primario `"es"` / `"en"`, default `"es"` ante ausente, vacío, fuera de catálogo o solo delimitadores `,`/`;`).
   - `docs/contracts/llm-service.openapi.yaml`: versión `3.18.0` (aditivo); se documenta el parámetro header opcional `AcceptLanguage` en `createTutorInteraction`.
   - `InputGuard.safeRedirect(language)`, `TutorIntentGate.Blocked.jailbreak(language)` y `TutorInteractionService.unavailableMessage(language)`: localizan el aviso de rechazo por jailbreak (Capa 1) y el mensaje de contingencia por caída del proveedor según el idioma de la plataforma (`"es"` o `"en"`).
   - `TutorIntent` y `OutputAntiLeakGuard`: avisos fijos de Capa 4 (`off_topic`, `offensive`, `asks_solution`/`manipulation`) y marcadores de Capa 6 (`[Código oculto: intentá escribirlo vos / Hidden code: try writing it yourself]` y redirección socrática) bilingües (`es / en`).
2. **Problema 2 — Mimetismo lingüístico y desempate por plataforma:**
   - `prompts/tutor/user-v1.txt` y `prompts/tutor/user-v2.txt`: se inyecta `{idioma}` (`es (español / Spanish)` o `en (inglés / English)`) como idioma de desempate únicamente cuando el mensaje del alumno es agnóstico al idioma (solo código, símbolos o monosílabos neutros); cuando hay lenguaje natural claro, prevalece el idioma del mensaje del alumno.
3. **Problema 3 — Síntesis cross-lingual:**
   - `prompts/tutor/system-v1.txt`, `prompts/tutor/system-v2.txt` y `TutorPromptTemplate.DEFAULT_SYSTEM_PROMPT`: en la Regla Pedagógica 6 y la sección `MATERIAL DEL CURSO` se instruye explícitamente realizar síntesis cross-lingual cuando los fragmentos en `<material_curso>` están en un idioma distinto al de la consulta (explicar conceptos en el idioma de la conversación y preservar sin traducir identificadores y código).

## Por qué

En la plataforma, el usuario puede navegar la interfaz en español o inglés (`Accept-Language`), redactar su consulta en cualquiera de los dos idiomas y consultar material pedagógico subido por los docentes en español o inglés.

Alternativas evaluadas y descartadas para el cruce de idiomas en RAG:
- **Traducción previa de la consulta (Query translation):** descartada por penalizar la latencia del Tutor con 400–1200 ms adicionales y costo extra de tokens por llamada previa.
- **Traducción del corpus en ingesta:** descartada por duplicar almacenamiento en `rag_documents`/`rag_chunks` y complejizar el ciclo de vida de los documentos.

La solución adoptada aprovecha que el modelo de embeddings en proceso (`multilingual-e5-base`, 768 dimensiones) genera un espacio semántico compartido multilingüe (con prefijos `query: ` y `passage: `). Una consulta en inglés recupera vectorialmente los fragmentos más pertinentes en español en `pgvector`. El LLM del Tutor, instruido mediante la directiva cross-lingual, realiza la síntesis pedagógica en el idioma del estudiante sin contaminación lingüística.

## Delimitación de equipo y no invasión

- **Cero cambios en base de datos:** sin migraciones SQL ni alteraciones en `rag_documents` ni `rag_chunks`.
- **Cero cambios en ingesta y RAG (EP-09):** no se modificaron `RagChatService`, `prompts/tutor-rag/*`, `CitationCheck`, `TutorMaterialLookup`, `RagQueryService` ni configuración alguna en `application.yml`.
- Se preserva el aislamiento entre el código de soporte RAG y el pipeline conversacional del Tutor.

## Verificación

- `TutorInteractionControllerCoverageTest` y `TutorInteractionHttpTest`: normalización de `Accept-Language` (null, vacío, `,`, `;`, `,,,`, `>256` chars, `es-AR`, `en-US`, `fr-FR`) y localización de respuestas de contingencia y jailbreak.
- `TutorPromptAndMetricsComprehensiveTest`: renderizado de plantillas `v1` y `v2` con `{idioma}`, mimetismo lingüístico y síntesis cross-lingual.
- `TutorMaterialLayerTest`, `TutorIntentTest` y `OutputAntiLeakGuardCoverageTest`: validación de avisos y flujo con/sin material.
