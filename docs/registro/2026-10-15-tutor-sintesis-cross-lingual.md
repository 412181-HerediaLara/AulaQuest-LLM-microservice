# Tutor — síntesis cross-lingual ante disparidad entre consulta del alumno y material RAG

Fecha: 2026-10-15. Épica «EP-05 / G03 — Tutor Inteligente».
Alcance: resolución del «Problema 3» de internacionalización del Tutor (consulta en un idioma y material del curso en otro).
Estado: implementado y probado en feature/ep05-tutor-i18n-multilingue.

## Qué cambia

Se incorporan directivas formales de **síntesis cross-lingual** en el prompt de sistema del Tutor socrático:
1. `prompts/tutor/system-v1.txt`: en la Regla Pedagógica 6 se instruye que ante conceptos o material de referencia en un idioma distinto al de la consulta, el tutor sintetice y explique en el idioma de la consulta formulada por el estudiante.
2. `prompts/tutor/system-v2.txt`: se actualiza la Regla 6 y la sección `MATERIAL DEL CURSO` para requerir explícitamente síntesis cross-lingual cuando los fragmentos en `<material_curso>` provienen de un apunte en un idioma distinto (ej. material en español y consulta en inglés, o viceversa), instruyendo explicar los conceptos en el idioma de la conversación y preservar sin traducir nombres de clases, métodos, variables, firmas y código.
3. `TutorPromptTemplate.java`: se sincroniza la constante `DEFAULT_SYSTEM_PROMPT` con la misma directiva para mantener paridad en caso de contingencia por falla de I/O en disco.
4. `TutorPromptAndMetricsComprehensiveTest.java`: se añaden pruebas unitarias que validan el renderizado de estas directivas en ambas plantillas (`v1` y `v2`).

## Por qué

En la plataforma, el material pedagógico de una cohorte suele ser subido por los docentes en español (apuntes, filminas o PDFs teóricos), mientras que un alumno puede preferir interactuar con el Tutor formulando sus dudas en inglés (o viceversa). 

Alternativas evaluadas y descartadas en la definición arquitectónica:
- **Traducción previa de la consulta (Query translation):** descartada por penalizar la latencia del Tutor con 400–1200 ms adicionales y costo extra de tokens por llamada previa.
- **Traducción del corpus en ingesta:** descartada por duplicar almacenamiento en `rag_documents`/`rag_chunks` y complejizar el ciclo de vida de los documentos.

La solución adoptada aprovecha que el modelo de embeddings en proceso (`multilingual-e5-base`, 768 dimensiones) genera un espacio semántico compartido multilingüe (con prefijos `query: ` y `passage: `). Una consulta en inglés recupera vectorialmente los fragmentos más pertinentes en español en `pgvector`. El LLM del Tutor, instruido mediante la directiva cross-lingual, realiza la síntesis pedagógica en el idioma del estudiante sin contaminación lingüística.

## Delimitación de equipo y no invasión

- **Cero cambios en base de datos:** sin migraciones SQL ni alteraciones en `rag_documents` ni `rag_chunks`.
- **Cero cambios en ingesta y RAG:** no se modificó `RagChatService`, `CitationCheck`, `TutorMaterialLookup`, `RagQueryService` ni configuración alguna en `application.yml`.
- Se preserva el aislamiento entre el código de soporte RAG y el pipeline conversacional del Tutor.

## Verificación

- `TutorPromptAndMetricsComprehensiveTest`: validación del renderizado de plantillas `v1` y `v2` con directiva cross-lingual y mimetismo.
- `TutorMaterialLayerTest`: validación del flujo con y sin material (`v2` vs `v1`).
- Suite completa del Tutor (`mvnw.cmd test -pl app -Dtest=*Tutor*`): 331 pruebas ejecutadas, 0 fallos, 0 errores (`BUILD SUCCESS`).
