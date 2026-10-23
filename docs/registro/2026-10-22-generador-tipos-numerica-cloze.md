# Generador — dos tipos nuevos: numérica y Cloze

Fecha: 2026-10-22. Épica «EP-11 · Generador de preguntas teóricas».
Contrato `llm-service.openapi.yaml` 4.11.0 → 4.12.0, solo agregado (`develop` usó la 4.11.0 para el copiloto de autoría). Sin migración ni configuración nueva.

## Decisión anterior

El generador producía 7 de los 15 tipos del banco de Tema 04. `NUMERIC` y `CLOZE` habían quedado para una
segunda etapa ([registro anterior](2026-10-22-generador-tipos-emparejar-ordenar-completar.md)): faltaba
definir el margen de la numérica y el alcance de Cloze.

## Motivo

Con Tema 04 se acordó generar los tipos que usan el material del curso, y eso incluye la numérica y Cloze.
Se hacen los dos en un mismo cambio porque un hueco de Cloze puede ser numérico.

## Regla vigente

| Tipo | Lo que devuelve el modelo (camelCase) | Borrador y edición (snake_case) | Reglas |
|---|---|---|---|
| `NUMERIC` | `expectedValue`, `tolerance` | `expected_value`, `tolerance` | números JSON; `tolerance` mayor o igual a 0 |
| `CLOZE` | `text`, `blanks: [{type, …}]` | `text`, `blanks: [{type, points, …}]` | 2 a 5 huecos; un `___` en `text` por hueco; cada hueco con las reglas de su tipo; `points` mayor que 0 |

- **Margen de la numérica:** lo propone el modelo (0 si el valor es exacto) y el docente lo puede editar.
- **La numérica sale del apunte:** `AnswerGrounding` exige que el valor aparezca en el fragmento. Compara por
  valor y admite coma o punto decimal: 0.75 queda respaldado por "0,75", y 8 por "8" o "8,0". No lo respaldan
  un número más largo ("443" no respalda 43), uno con otros decimales ("8,5" no respalda 8), uno con otro
  signo ni uno pegado a letras ("IPv4").
- **Alcance de Cloze (aprobado antes de implementar):**
  - entre 2 y 5 huecos (el prompt pide 2 o 3). Con un solo hueco sería una pregunta común;
  - tipos de hueco: `MULTIPLE_CHOICE`, `SHORT_ANSWER` y `NUMERIC`, los tres que el generador ya sabe validar.
    Cada hueco cumple las mismas reglas que la pregunta de ese tipo (por ejemplo, exactamente 4 opciones),
    y en la generación los huecos de palabra y numéricos tienen que salir del fragmento;
  - puntos: los pone el servicio, no el modelo, con 1 por hueco. El docente los edita (número mayor que 0).
    `total_points` no viaja: es la suma y se calcula al importar al banco. Corrección del 2026-10-23 (revisión
    del PR #282): la primera versión aceptaba `points` si el modelo lo mandaba. Ahora la generación y la
    regeneración lo ignoran (`QuestionJsonReader.read`), y solo la edición del docente lo lee
    (`QuestionJsonReader.readEdition`);
  - edición: el docente manda la lista completa de huecos y puede cambiar el tipo de uno. Un hueco nulo,
    un tipo inválido o puntos nulos responden 400.
- Los errores de cada hueco llevan su número ("hueco 2: …") para que el modelo sepa cuál corregir al regenerar.
- La versión de las instrucciones pasa a `generator-theory-v3`: el texto de los siete tipos anteriores no
  cambió, pero el prompt suma los dos formatos nuevos.
- Sin migración: el tipo se guarda como texto (`VARCHAR(20)`) y la respuesta como JSON. La lectura de la base
  es estricta, igual que en los tipos del registro anterior: un campo faltante es un dato roto.

## Qué cambia en cada lado

- **`llm-service`:** este cambio.
- **Front:** sumar `numeric` y `cloze` al pedido, mostrar y editar sus campos en el borrador y convertirlos al
  banco al importar. La conversión está en
  [el contrato con Tema 04](../contracts/equipos/tema-04-desafios-teoricos.md) (sección 9).
- **Tema 04:** nada. El banco ya acepta y valida los dos tipos. Su validador de Cloze no controla que haya un
  `___` por hueco; el generador sí.

## Archivos

- Dominio: `QuestionType` (2 valores al final, para no cambiar el desempate del reparto), `QuestionAnswer`
  (`Numeric`, `Cloze`, `Blank`) y `AnswerGrounding` (numérica y huecos de Cloze).
- Lectura y validación: `ClozeAnswerReader` (nuevo), `QuestionJsonReader` y `StructuredAnswerReader`
  (comparte el control del texto con huecos).
- Prompt: `QuestionPrompt` (formatos nuevos y versión `v3`).
- Persistencia: `DraftAnswerJson` y `ClozeAnswerJson` (nuevo; separado para que `DraftAnswerJson` no crezca).
- API: `GenerationDraftController` (`expected_value`, `tolerance`, `blanks` y `BlankBody`) y
  `DraftReviewService` (edición: `NumericEdit`, `BlankEdit`).
- Proveedor simulado: `GeneratorQuestionFactory`. La numérica toma un número del fragmento; si no hay, manda
  un valor que el validador rechaza. Cloze arma un hueco de opción múltiple y uno de palabra, y uno numérico
  si el fragmento tiene números.
- Contrato: `llm-service.openapi.yaml` 4.12.0 (`DraftQuestionBlank` nuevo).
- Docs: `04-esquema-preguntas-teoricas.md`, `05-pedido-de-generacion.md`, `tema-04-desafios-teoricos.md`,
  `ejemplo-contrato-preguntas-teoricas-tema-04.md` y su JSON de prueba.

## Evidencia de prueba

- Tests unitarios del generador y del contrato en verde (554 en `app` y 38 en `provider-fake`), con casos nuevos:
  - `ClozeAnswerReaderTest` (nuevo): lectura válida de los dos tipos, 1 punto por defecto, puntos del docente,
    y cada regla que rechaza (número no numérico, margen negativo, cantidad de huecos, marcadores, tipo de hueco
    inválido o vacío, reglas de cada subtipo, puntos 0 o nulos).
  - `AnswerGroundingTest`: número con coma o punto, negativo, sin respaldo, dentro de otro número, pegado a
    letras; y cada hueco de Cloze revisado con su número.
  - `DraftAnswerJsonTest`: ida y vuelta, claves en snake_case, hueco de otro tipo y campos faltantes.
  - `GenerationDraftControllerTest`: el borrador devuelve los campos nuevos en snake_case (cada hueco solo con
    los de su tipo) y la edición los recibe, incluido un hueco nulo.
  - `DraftReviewServiceTest`: la edición de los dos tipos pasa por la validación; una edición inválida no se guarda.
  - `FakeAiProviderAdapterTest`: el simulado toma el número del fragmento y arma el hueco numérico solo si hay números.
  - `ContractExampleTest`: el ejemplo de contrato tiene los nueve tipos y cada uno pasa la validación y el respaldo.
- **Tests ajustados (no borrados):**
  - `QuestionTypeTest` usaba `"NUMERIC"` como nombre desconocido; ahora usa `"CALCULATED"`.
  - `GenerationRequestParametersTest`: la lista de claves suma `numeric` y `cloze`.
  - `FakeGeneratorContractTest`: los 18 fragmentos del material de demo no tienen números, así que la numérica
    tiene que fallar por respaldo en ellos (antes se exigía que todos los tipos pasaran). Se sumó un caso con
    un fragmento con números, donde la numérica y Cloze pasan.
- Checkstyle y PMD sin violaciones.
- `JdbcGenerationDraftStoreIT` (Postgres en Testcontainers, 12 tests): numérica y Cloze se guardan y se leen
  con sus números, sus puntos y sus huecos.
- **Prueba local de punta a punta** con la imagen de esta rama y la de Tema 04 (`develop`), con Cursos, gateway
  y modelo simulados. El material de demo no tiene números, así que se montó una copia, solo en el stack local,
  con un documento extra que sí tiene (puertos 80 y 443, IPv4 de 32 bits en 4 octetos, factor de carga 0,75):
  - numérica sobre el material de demo: `READY`, con la pregunta fallida por "expectedValue debe aparecer en el
    fragmento fuente";
  - numérica y Cloze sobre el documento con números (un pedido por tipo, porque cada pregunta necesita su propio
    fragmento): `READY`. La numérica tomó 4 del fragmento; la Cloze salió con huecos de opción múltiple, palabra
    y numérico (0.75, respaldado por "0,75");
  - edición: margen negativo, valor faltante, hueco nulo, puntos 0 y tipo de hueco inválido responden `400`
    con el motivo; margen 1 y 2 puntos en un hueco responden `200`;
  - aprobar las preguntas y los borradores: `APPROVED`;
  - importarlas al banco de Tema 04 con la conversión documentada: `201` las dos, y el banco validó la numérica y
    los tres huecos de la Cloze (`total_points` 4); importar otra vez: `200` con el mismo ítem;
  - una Cloze con `total_points` distinto de la suma: el banco responde `400` (`points_sum_mismatch`).

## Riesgos y qué no cubre

- **La numérica depende del material.** Los apuntes de programación tienen pocos números: en un fragmento
  sin números, la numérica se regenera hasta el tope y queda fallida. Es esperable. El material de demo no
  tiene números.
- **Cloze es el formato más grande para el modelo:** se esperan más regeneraciones. Falta medirlo con el
  modelo real.
- La edición del docente no pasa por el respaldo en el fragmento (igual que en los demás tipos).
- El front no muestra ni importa todavía los tipos nuevos.
- El gate completo (`./mvnw verify` con cobertura) queda para CI: el equipo local tiene 8 GB y se queda sin memoria.
