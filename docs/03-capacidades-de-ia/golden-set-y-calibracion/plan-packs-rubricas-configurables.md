# Plan de implementación: packs de rúbrica configurables

## Objetivo

Permitir que un docente cree packs de rúbrica propios para un curso y elija una versión publicada del pack al iniciar una calibración. Un pack puede tener cualquier cantidad de dimensiones y cada dimensión define su clave, nombre, criterio, anclas y peso.

Las cinco dimensiones institucionales existentes continúan funcionando para preservar calibraciones y evaluaciones históricas. No son un límite para los packs nuevos.

## Modelo de dominio

| Concepto | Representación | Regla |
| --- | --- | --- |
| Pack de rúbrica | `rubric_family` de alcance `COURSE` | Agrupa sus versiones. |
| Versión | `rubric_version_v2` | Una versión publicada es inmutable. |
| Dimensión | `rubric_custom_dimensions` | Pertenece a una versión y tiene clave libre. |
| Pack modular | `rubric_kind = MODULAR_CUSTOM` | Admite una o más dimensiones. |

Un borrador de pack permite agregar, quitar, renombrar y reponderar dimensiones. Quitar una dimensión la elimina sólo del borrador. Para modificar una versión publicada se crea una nueva versión.

Un pack sólo se retira de forma lógica cuando no tiene corridas, activaciones, asignaciones ni evaluaciones vinculadas. Las versiones publicadas usadas permanecen disponibles para auditoría y reproducción.

## Reglas de publicación

Una versión modular se publica únicamente cuando:

- Tiene una o más dimensiones.
- Cada `key` es única, no vacía y estable dentro de la versión.
- Cada dimensión tiene `label`, `criterion` y anclas baja, media y alta completas.
- Cada peso es mayor que cero y la suma es exactamente `100`.
- El Golden Set seleccionado contiene una referencia humana para cada clave del pack.

Si cambia el conjunto de claves, el flujo debe derivar o copiar el Golden Set y completar las referencias faltantes antes de permitir una calibración.

## Contrato HTTP

Incorporar el recurso de packs sin modificar las rutas institucionales existentes:

```text
GET    /courses/{courseId}/rubric-packs
POST   /courses/{courseId}/rubric-packs
GET    /courses/{courseId}/rubric-packs/{versionId}
PATCH  /courses/{courseId}/rubric-packs/{versionId}
POST   /courses/{courseId}/rubric-packs/{versionId}/publish
POST   /courses/{courseId}/rubric-packs/{versionId}/next-version
DELETE /courses/{courseId}/rubric-packs/{versionId}
```

El `POST` y `PATCH` reciben el nombre del pack y sus dimensiones:

```json
{
  "name": "Resolución de problemas",
  "dimensions": [
    {
      "key": "argumentacion",
      "label": "Argumentación",
      "criterion": "Sostiene decisiones con evidencia verificable.",
      "anchors": {
        "low": { "behavior": "Sin evidencia", "reference_score": 20, "example": "Afirma sin justificar" },
        "medium": { "behavior": "Evidencia parcial", "reference_score": 60, "example": "Justifica parte de la solución" },
        "high": { "behavior": "Evidencia suficiente", "reference_score": 90, "example": "Relaciona evidencia y decisión" }
      },
      "weight": 35
    }
  ]
}
```

`POST /courses/{courseId}/calibrations` mantiene `rubric_version_id`. Una versión publicada de pack es una selección válida.

## Backend

1. Crear `CourseRubricPackService` para crear, leer, actualizar, versionar, publicar y retirar packs modulares de curso.
2. Reutilizar `rubric_custom_dimensions` y los métodos de persistencia modular ya existentes; no crear una tabla de packs adicional.
3. Agregar validación de dimensiones libres y anclas para borradores y publicación.
4. Extender el repositorio para clonar dimensiones modulares al crear una nueva versión.
5. Mantener `RubricDraftService` y los DTO institucionales para compatibilidad con los packs heredados.
6. Resolver claves y pesos dinámicos en `CalibrationRunRepository` para toda versión `MODULAR_CUSTOM` de curso.
7. Reemplazar el rechazo actual de `MODULAR_CUSTOM` en `CalibrationEvaluationRunner` por la ejecución dinámica.
8. Validar la cobertura completa de referencias humanas del Golden Set antes de encolar una calibración modular.
9. Mantener desactivada la evaluación productiva modular hasta que Tema 05 acepte `dimensions` como mapa libre en el contrato de score y evento publicado.

## Frontend Workbench

La sección **Packs de rúbrica** debe incluir:

- Lista de packs, versión, estado y cantidad de dimensiones.
- Creación de un pack vacío o desde el pack institucional de cinco dimensiones.
- Editor de borrador con agregar dimensión, quitar dimensión, editar clave, nombre, criterio, anclas y peso.
- Validación visible de claves duplicadas, anclas incompletas y suma distinta de `100`.
- Publicación, nueva versión y retiro lógico cuando corresponda.
- Selector del wizard de calibración que liste versiones publicadas de packs.
- Flujo de Golden Set derivado cuando las claves cambien.

## Secuencia de entrega

1. Actualizar OpenAPI y los DTOs de packs modulares.
2. Implementar persistencia, servicio y controlador de packs.
3. Integrar selección del pack, Golden Set y calibración dinámica.
4. Actualizar el editor y selector del Workbench.
5. Activar la evaluación modular sólo después de integrar el contrato de Tema 05.

## Criterios de aceptación y pruebas

1. Crear y publicar un pack con tres dimensiones.
2. Partir de cinco dimensiones, quitar dos y agregar tres nuevas.
3. Rechazar claves duplicadas, pesos inválidos y anclas incompletas.
4. Crear una nueva versión sin alterar la versión publicada anterior.
5. Retirar un borrador sin uso y rechazar el retiro de un pack publicado o utilizado.
6. Bloquear la calibración si falta una referencia humana por dimensión en el Golden Set.
7. Ejecutar una calibración modular y verificar scores por claves dinámicas.
8. Confirmar que las rúbricas institucionales y las corridas históricas siguen reproduciéndose sin cambios.

### Trazabilidad criterio → prueba

| # | Criterio | Prueba | Estado |
| --- | --- | --- | --- |
| 1 | Crear y publicar un pack con tres dimensiones | `CourseRubricPackServiceTest#publishesThreeCompleteDimensionsWhoseWeightsSumOneHundred` | Cubierto |
| 2 | Partir de cinco dimensiones, quitar dos y agregar tres nuevas | `CourseRubricPackServiceTest#updatesADraftRemovingTwoOfFiveInstitutionalDimensionsAndAddingThreeNewOnes` | Cubierto |
| 3 | Rechazar claves duplicadas, pesos inválidos y anclas incompletas | `CourseRubricPackServiceTest#rejectsDuplicateKeysAndIncompleteAnchorsInDrafts` | Cubierto |
| 4 | Crear una nueva versión sin alterar la versión publicada anterior | `CourseRubricPackServiceTest#clonesPublishedPackAsANewDraftWithoutChangingTheSourceVersion` | Cubierto |
| 5 | Retirar un borrador sin uso y rechazar el retiro de un pack publicado o utilizado | `CourseRubricPackServiceTest#retiresOnlyWhenRepositoryConfirmsTheDraftIsUnused` + `#retiresAnUnusedDraftWhenRepositoryConfirmsNoLinkedUsage` | Cubierto |
| 6 | Bloquear la calibración si falta una referencia humana por dimensión en el Golden Set | `CalibrationRunServiceCoverageTest` (rechazo al encolar) + `CourseRubricPackServiceTest#rejectsPublishingWhenGoldenSetMissesARequiredDimensionReference` (rechazo al publicar) | Cubierto |
| 7 | Ejecutar una calibración modular y verificar scores por claves dinámicas | `CalibrationFlowIT#configurableCoursePackIsPublishedAndProducesDynamicCalibrationScores` | Cubierto (ejecutado con Colima arriba) |
| 8 | Confirmar que las rúbricas institucionales y las corridas históricas siguen reproduciéndose sin cambios | El resto de `CalibrationFlowIT` (9 casos institucionales: aprobación, activación, expiración, errores de proveedor, respuesta malformada) sigue pasando en la misma corrida | Cubierto |

**Bugs reales encontrados y corregidos al ejecutar la evidencia (no eran gaps de redacción, sino defectos):**
- `CourseRubricPackService` estaba declarada `final` pero usa `@Transactional`; Spring no puede generar el proxy CGLIB sobre una clase final. Se quitó `final` (convención ya usada por `CalibrationRunService`/`RubricDraftService`).
- `CourseGoldenSetRepository#hasCompleteReferenceScores` usaba el operador JSONB `?` (existe clave) dentro de una query JDBC; JDBC interpreta cualquier `?` como placeholder de bind y rompía el conteo de parámetros. Se reemplazó por `jsonb_exists(...)`.
- La misma consulta comparaba claves en forma case-sensitive, pero las claves institucionales se devuelven en minúscula desde `effectiveDimensions` mientras los Golden Sets históricos las persisten en mayúscula (precedente ya documentado en `V9__normalize_reference_score_keys_for_version_cloning.sql`). Se corrigió a comparación case-insensitive.
- El IT de punta a punta tenía anclas sin el campo `example`, y el mock de proveedor institucional (`provider()`) respondía con el esquema plano antiguo en vez del contrato WP10-B (`schemaVersion`/`profileHash`/`scores[]`) ya exigido por `CalibrationEvaluationRunner#evaluateCase`. Se corrigieron ambos en el test.

**Estado actual:** los 10 casos de `CalibrationFlowIT` (institucionales + modular) y los 8 de `CourseRubricPackServiceTest` pasan. Pendiente: correr `./mvnw verify` completo una sola vez al cierre total de la rama (ver §6.D de `AGENTS.md`) y confirmar si las 2 fallas de `LabSessionService` en frontend siguen vigentes — no se tocó frontend en esta sesión.
