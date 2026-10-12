# Tutor — aviso cuando la búsqueda de material vence su plazo

Fecha: 2026-10-11. US #4369, seguimiento de la tarea #4398. Estado: en feature, gate aprobado.
No enciende la Capa 3 ni cambia su plazo.

## Qué cambia

Cuando la búsqueda de material del curso no termina dentro de su plazo, `TutorMaterialLookup`
escribe una línea `WARN`:

```
Búsqueda de material del tutor fuera de plazo [curso=…, plazo_ms=…]
```

Antes ese caso solo quedaba en la métrica `llm.tutor.retrievals` con `result=timeout`. El
tutor sigue respondiendo sin material, igual que antes.

- Lleva el curso y el plazo configurado. No lleva el mensaje del alumno.
- Sale cada vez que vence el plazo. Como la búsqueda no terminó, no se sabe si había material;
  en un curso sin material la búsqueda termina enseguida y no vence.

No hay cambios de contrato, de esquema, de configuración ni de dependencias. No se tocó el
código del RAG.

## Por qué

El equipo del RAG encendió la capa en local con embeddings reales y vio que el tutor usaba el
material solo en una parte de los turnos, sin ningún aviso. Su medición, informada el
2026-10-12 y no repetida para este cambio:

| `LLM_TUTOR_RETRIEVAL_TIMEOUT_MS` | Turnos con material |
|---|---|
| 800 (valor por defecto) | 12 de 30 |
| 1200 | 30 de 30 |
| 1500 | 30 de 30 |
| 2000 | 30 de 30 |

El embedding de la consulta (`gemini-embedding-001`) tiene dos velocidades: cerca de 0,40 s y
entre 1,08 y 1,22 s. El plazo de 800 ms cae entre las dos.

## Decisiones

- **Se agrega el aviso.** No cambia el comportamiento y hace visible el caso.
- **No se cambia el plazo por defecto.** El valor propuesto es 1500 ms, pero la medición usó el
  modelo de prueba del tutor, que responde al instante. Lo que el tutor espera por el material
  se descuenta del plazo del modelo (2,5 s en total): con 1500 ms al modelo le queda como mínimo
  1 s. Si el modelo real tarda más, el alumno recibe `unavailable`.

## Pendiente

| Qué | De quién depende |
|---|---|
| Repetir la medición con el modelo real del tutor y plazo 1500 ms: turnos con material y respuestas `unavailable` | Asignación del modelo real en el servidor (tareas #4399 y #4402) y equipo del RAG |
| Cambiar el valor por defecto del plazo | Esa medición |
| Encender la Capa 3 | Lo anterior, el umbral de respaldo del RAG (#3999) y la aceptación del equipo |

## Verificación

- `TutorMaterialLayerTest`: dos pruebas nuevas. Una comprueba que el fuera de plazo deja un
  único `WARN` con el curso y el plazo, sin el mensaje del alumno. La otra, que una búsqueda
  que llega a tiempo no deja ningún aviso.
