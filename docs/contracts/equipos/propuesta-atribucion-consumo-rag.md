# Propuesta al dueño del RAG: atribuir el consumo de embeddings al curso

> **Estado: PROPUESTA.** Este documento no modifica código del RAG. Es la entrega de la HU T4
> (Taiga ref 7858) para que el equipo dueño del RAG decida cómo y cuándo aplicarla.

## Qué se pide

Que cada llamada de embeddings del RAG llegue al AI Gateway con **dominio `rag`** y el **curso-cohorte**
del material, para que el consumo de la ingesta y del indexado se vea por curso. No hay alumno en la
ingesta. Sin esto, esas llamadas quedan registradas como `unattributed` y sin curso, y el resto sigue
funcionando igual.

## Cómo funciona hoy el mecanismo (ya en el repo)

- `AiCallScope.with(atribución, () -> trabajo)` abre un alcance en el hilo actual. Todo lo que el
  trabajo envíe al Gateway en ese hilo se registra con esa atribución. Al terminar, el alcance se cierra
  aunque haya una excepción.
- `GatewayExecutor.Spec` tiene un cuarto componente opcional, `AiCallAttribution`. El constructor de
  tres argumentos sigue funcionando.
- `ModelInvocationService` y `GatewayQuestionModel` ya leen `AiCallScope.current()` al armar su `Spec`.

## Cambios propuestos (los aplica el equipo del RAG)

1. **`EmbeddingInvocationService`** (línea del `new GatewayExecutor.Spec<>(...)`, hoy cerca de la 135):
   agregar `AiCallScope.current()` como cuarto argumento, igual que en `ModelInvocationService`.
2. **Abrir el alcance en quien conoce el curso**, alrededor de las llamadas de embeddings:

| Archivo | Llamada | Curso disponible |
|---|---|---|
| `RagIngestionService` | `embeddings.embedBatch(lot, embeddingTimeout)` | cohorte del material que se ingiere |
| `RagMaterialIndexer` | `embeddings.embedBatch(lot, embeddingTimeout)` | cohorte del material |
| `RagVisualIndexer` | `embeddings.embed(content, embeddingTimeout)` | cohorte del material |
| `RagReindexService` | `embeddings.embedBatch(..., timeout)` | cohorte del reindexado |
| `RagChatService` | `embeddings.embed(request.pregunta(), ...)` y `invokeWithActor(TUTOR, ...)` | cohorte de la consulta; el alumno puede informarse si el pedido lo trae |

Forma del cambio:

```java
var embedded = AiCallScope.with(
    new AiCallAttribution(AiCallDomain.RAG, courseCohortId, null),
    () -> embeddings.embedBatch(lot, embeddingTimeout));
```

Si el id del curso llega como texto y puede no ser UUID, `AiCallAttribution.lenient(dominio, curso,
usuario)` deja vacío lo que no sea UUID en lugar de inventarlo.

## Lo que no cambia ni se pide

- Ninguna llamada se bloquea, se retrasa ni se rechaza por falta de atribución.
- No se informa contenido de documentos ni de consultas: solo dominio, curso y, si existe, usuario.
- No cambia ningún contrato OpenAPI ni AsyncAPI.

## Cómo comprobarlo

Una prueba con el registro simulado que ejecute una ingesta y verifique que la fila guardada trae
dominio `rag` y el curso del material; y otra, sin aplicar el alcance, que verifique que la fila queda
`unattributed` sin que nada falle (escenario 2 de la HU).

## Decisión que queda en el equipo del RAG

Si prefieren no tocar esos servicios, la atribución puede resolverse en un único punto, el adaptador que
llama a `EmbeddingInvocationService`, siempre que ese punto conozca el curso.
