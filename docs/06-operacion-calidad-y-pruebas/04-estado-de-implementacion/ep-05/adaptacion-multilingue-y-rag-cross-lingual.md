# Adaptación multilingüe del tutor, mimetismo lingüístico y síntesis cross-lingual con RAG

> **Historia y registro asociados:**
> - Historia de Usuario: [`LLM-EP05-H05`](../../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-05/h05.md)
> - Tareas SMART: [`tareas/ep-05/h05.md`](../../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/tareas/ep-05/h05.md)
> - Registro de decisión: [`2026-10-20-tutor-guardarrailes-idioma-unico.md`](../../../registro/2026-10-20-tutor-guardarrailes-idioma-unico.md) (reemplaza la decisión preliminar del 15/10)
> - Evidencia en servidor: [`2026-10-18-verificacion-tutor-rag-multilingue-servidor.md`](../../../registro/2026-10-18-verificacion-tutor-rag-multilingue-servidor.md)

---

## 1. Contexto y problema de ingeniería

En la plataforma educativa, un estudiante que resuelve un desafío práctico interactúa con tres
dimensiones lingüísticas que pueden o no coincidir en un mismo turno conversacional:

1. **Idioma de la interfaz de usuario (`Accept-Language`):** el alumno puede navegar la aplicación
   en español (`es`, `es-AR`) o en inglés (`en`, `en-US`).
2. **Idioma de la consulta del alumno (`message`):** independientemente de cómo esté configurada su
   interfaz, el alumno puede redactar su pregunta en español, en inglés, o bien enviar una entrada
   agnóstica al idioma (por ejemplo, pegar únicamente un bloque de código fuente Java/TypeScript o
   una traza de error).
3. **Idioma del material pedagógico del curso (`<material_curso>`):** los docentes de una cohorte
   suben apuntes de cátedra en español (por ejemplo, PDFs de *Algoritmos* o *Microservicios Spring
   Boot*) junto con documentación técnica oficial en inglés (por ejemplo, *Angular Overview*).

Si el tutor no coordina explícitamente estas tres señales, ocurren tres defectos:
- Los avisos fijos de bloqueo o contingencia se muestran en un único idioma rígido o mezclan idiomas indebidamente.
- Ante fragmentos RAG en otro idioma, el modelo sufre **contaminación lingüística** (responde en el
  idioma del documento recuperado o mezcla español e inglés en la misma oración).
- Ante consultas compuestas solo por código, el modelo elige arbitrariamente el idioma de respuesta.

---

## 2. Arquitectura de la solución en las 6 capas del Tutor

El siguiente diagrama resume cómo fluye la señal de idioma y cómo actúa cada una de las 6 capas de
seguridad y contexto de `TutorInteractionService`:

```mermaid
flowchart TD
    A["POST /api/llm/tutor/interactions<br/>Header opcional: Accept-Language"] --> B["TutorInteractionController.normalizeLanguage()<br/>Trunca a 256 chars, descarta ';q=', normaliza a {'es', 'en'} (default 'es')"]
    B --> C{"Capa 1: InputGuard<br/>¿Jailbreak / Inyección?"}
    C -- "Sí (Bloqueo inmediato)" --> C1["TutorIntentGate.Blocked.jailbreak(language)<br/>Devuelve SAFE_REDIRECT_ES o SAFE_REDIRECT_EN<br/>(Sin gastar cuota ni llamar al LLM)"]
    C -- "No" --> D["Control de Cuota (TutorQuotaPolicy)<br/>En Paralelo: Capa 3 (RAG) + Capa 4 (TutorIntentClassifier)"]
    D --> E{"Capa 4: TutorIntentGate<br/>¿Intención no legítima?"}
    E -- "off_topic / offensive / asks_solution" --> E1["Aviso determinístico en idioma único (es o en)<br/>TutorIntent.notice(language)<br/>Tiempo constante O(1), sin llamada extra al LLM"]
    E -- "legitimate" --> F["Capa 3: TutorMaterialLookup<br/>Embeddings en proceso (multilingual-e5-base, 768d)<br/>Recupera top-3 chunks de pgvector sin query translation"]
    F --> G["Capa 2 y 5: TutorPrompts + TutorPromptTemplate<br/>Sin material -> v1 | Con material -> v2<br/>Inyecta {idioma}, Regla 6 (Mimetismo) y Síntesis Cross-Lingual"]
    G --> H{"Invocación al Modelo (AI Gateway)"}
    H -- "Timeout / Error de Proveedor" --> H1["Contingencia localizada:<br/>UNAVAILABLE_MESSAGE_ES o UNAVAILABLE_MESSAGE_EN"]
    H -- "Respuesta generada" --> I{"Capa 6: OutputAntiLeakGuard<br/>¿Filtra solución o código?"}
    I -- "Fuga en high / solución" --> I1["Reemplazo seguro en idioma del pedido<br/>safeReplacement(language)"]
    I -- "Código en medium" --> I2["Oculta bloque con marcador en idioma del pedido<br/>hiddenCode(language)"]
    I -- "Limpia" --> J["Persistencia en PostgreSQL (llm.messages)<br/>Respuesta Socrática en el idioma del alumno"]
```

---

## 3. Reglas de precedencia y decisión de idioma

La tabla siguiente define qué idioma recibe el alumno en cada escenario posible:

| Escenario | `Accept-Language` | Idioma del `message` | Idioma de `<material_curso>` | Idioma esperado de respuesta | Mecanismo responsable |
| :--- | :---: | :---: | :---: | :---: | :--- |
| Consulta natural en español | `es` o `en` | Español | Español (o sin RAG) | **Español** | Mimetismo lingüístico (Regla 6) |
| Consulta natural en inglés | `es` o `en` | Inglés | Inglés (o sin RAG) | **Inglés** | Mimetismo lingüístico (Regla 6) |
| **Cross-Lingual (`EN → ES`)** | `es` o `en` | **Inglés** | **Español** (ej. PDF cátedra) | **Inglés** *(términos técnicos intactos)* | Embeddings `multilingual-e5-base` + Síntesis Cross-Lingual (`system-v2.txt`) |
| **Cross-Lingual (`ES → EN`)** | `es` o `en` | **Español** | **Inglés** (ej. doc Angular) | **Español** *(términos técnicos intactos)* | Embeddings `multilingual-e5-base` + Síntesis Cross-Lingual (`system-v2.txt`) |
| Consulta solo código / ambigua | `en-US,en;q=0.9` | Agnóstico (`int a = 0;`) | Cualquiera | **Inglés** | Desempate por `{idioma}` (`en (inglés / English)`) |
| Consulta solo código / ambigua | Ausente o `es-AR` | Agnóstico (`int a = 0;`) | Cualquiera | **Español** | Desempate por `{idioma}` (`es (español / Spanish)`) |
| Bloqueo Capa 1 (Jailbreak) | `en-US` / `es-AR` | Cualquiera | No se consulta | **Inglés** / **Español** | `InputGuard.safeRedirect(language)` |
| Caída de proveedor (`unavailable`) | `en-US` / `es-AR` | Cualquiera | Cualquiera | **Inglés** / **Español** | `TutorInteractionService.unavailableMessage(language)` |
| Corte Capa 4 o Capa 6 | `en-US` / `es-AR` | Cualquiera | Cualquiera | **Inglés** / **Español** | Idioma único: `TutorIntent.notice(language)` y `OutputAntiLeakGuard.review(..., language)` |

---

## 4. Por qué se descartó *Query Translation* en favor de `multilingual-e5-base` + Síntesis en el Prompt

Al diseñar la recuperación de material cuando el alumno pregunta en inglés sobre un PDF en español
(o viceversa), se evaluaron tres alternativas arquitectónicas:

1. **Alternativa A — Traducción previa de la consulta (*Query Translation* con LLM):**
   - *Descartada:* requiere una llamada adicional al proveedor de IA antes de ejecutar la búsqueda
     vectorial, agregando entre **400 ms y 1.200 ms** al presupuesto estricto del turno (compartido
     con el clasificador de intención y el modelo tutor) y duplicando el consumo de tokens.
2. **Alternativa B — Traducción duplicada del corpus durante la ingesta:**
   - *Descartada:* duplica las filas en `rag_chunks`, encarece la ingesta y complejiza la baja e
     idempotencia de documentos.
3. **Alternativa C (Adoptada) — Espacio vectorial multilingüe compartido + Síntesis Cross-Lingual en el turno:**
   - El servicio ya calcula los embeddings en proceso con `intfloat/multilingual-e5-base` (ONNX,
     768 dimensiones), entrenado específicamente para alinear consultas (`query: ...`) y pasajes
     (`passage: ...`) en más de 100 idiomas dentro del mismo espacio coseno.
   - Una pregunta en inglés obtiene alta similitud coseno ($\ge 0{,}80$) contra el chunk relevante
     en español en `pgvector` en menos de **30 ms**, sin llamadas externas.
   - Finalmente, la plantilla `v2` instruye al LLM del tutor a sintetizar conceptualmente esos
     fragmentos en el idioma de la consulta del alumno sin traducir nombres de métodos, clases ni
     palabras reservadas del lenguaje de programación.

---

## 5. Cobertura de pruebas automatizadas

El comportamiento completo está resguardado por tres suites específicas en `app/src/test`:

- [`TutorMultilingualAndCrossLingualBddTest.java`](../../../../app/src/test/java/ar/edu/utn/frc/tup/piv/llm/application/service/TutorMultilingualAndCrossLingualBddTest.java):
  escenarios BDD de extremo a extremo en `TutorInteractionService` (monolingüe `es`/`en`,
  cross-lingual `EN → ES` con PDF de Spring, cross-lingual `ES → EN` con documentación de Angular,
  múltiples fragmentos bilingües, desempate por idioma de plataforma en consultas de solo código,
  conversación multi-turno cambiando de idioma y guardarraíles/contingencia localizados).
- [`TutorAcceptLanguageAndGuardrailsI18nTest.java`](../../../../app/src/test/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/TutorAcceptLanguageAndGuardrailsI18nTest.java):
  normalización RFC 9110 de `Accept-Language`, truncamiento a 256 caracteres, neutralización de
  inyecciones en cabeceras, propagación desde `TutorInteractionController` y localización
  en idioma único en `InputGuard`, `TutorIntent` y `OutputAntiLeakGuard`.
- [`TutorCrossLingualPromptAndRagSynthesisTest.java`](../../../../app/src/test/java/ar/edu/utn/frc/tup/piv/llm/application/service/TutorCrossLingualPromptAndRagSynthesisTest.java):
  invariantes de `system-v1.txt`, `system-v2.txt` y `DEFAULT_SYSTEM_PROMPT`, expansión de
  `{idioma}`, orden cronológico en historiales bilingües y neutralización estructural con
  `UntrustedText`.
