# ChangeSet de autoría · schema v1

> **Estado:** schema v1 implementado y validado en `llm-service`. Es el contenido que LLM publica en
> `GET /api/llm/v1/courses/{course_cohort_id}/practical-change-set-requests/{request_id}/change-set`.
> Contrato HTTP: [`equipos/llm-service-contrato-authoring-practicos.md`](equipos/llm-service-contrato-authoring-practicos.md).
>
> **Regla central:** LLM devuelve el **contenido final** de cada archivo, no un parche. Prácticos
> valida otra vez sus propios límites y el front incorpora los contenidos a Monaco sólo después de
> una aceptación explícita. La aceptación no ejecuta Git.

## 1. Forma exacta

```json
{
  "schema_version": 1,
  "request_id": "0b8f2e4a-1c3d-4e5f-8a9b-0c1d2e3f4a5b",
  "course_cohort_id": "8d7c6b5a-4f3e-2d1c-0b9a-8f7e6d5c4b3a",
  "challenge_id": "6f1c2a4e-7b3d-4a11-9c2e-2b9d0f7a1c33",
  "base_revision": "9d1f0c2ab34e5f60718293a4b5c6d7e8f9012345",
  "snapshot_sha256": "4f2c1d9a8b7e6c5d4a3b2c1d0e9f8a7b6c5d4e3f2a1b0c9d8e7f6a5b4c3d2e1f",
  "summary": "Agrega validaciones y sus pruebas.",
  "operations": [
    {
      "operation": "MODIFY",
      "path": "src/main/java/ar/edu/utn/Main.java",
      "before_sha256": "0a1b2c3d4e5f60718293a4b5c6d7e8f90123456789abcdef0123456789abcdef",
      "after_content": "contenido final completo"
    },
    {
      "operation": "CREATE",
      "path": "src/test/java/ar/edu/utn/hidden/MainHiddenTest.java",
      "before_sha256": null,
      "after_content": "contenido final completo"
    },
    {
      "operation": "DELETE",
      "path": "obsolete-file.txt",
      "before_sha256": "1f2e3d4c5b6a798807162534435261708f9e0d1c2b3a49586776859403a2b1c0",
      "after_content": null
    }
  ]
}
```

- JSON puro, objeto único, sin markdown, sin texto antes ni después y **sin campos desconocidos**.
- `schema_version` es exactamente `1`.
- Los nombres de campo van en `snake_case`.

## 2. Campos de contexto

| Campo | Tipo | Regla |
|---|---|---|
| `schema_version` | entero | Exactamente `1`. |
| `request_id` | UUID | UUID durable del pedido en LLM; es el `id` devuelto por el `POST`. Prácticos lo persiste y lo exige idéntico. |
| `course_cohort_id` | UUID | Debe coincidir exactamente con la cohorte del pedido persistido. |
| `challenge_id` | UUID | Debe coincidir exactamente con el desafío del pedido persistido. |
| `base_revision` | string | Debe coincidir exactamente con la revisión enviada en el pedido. |
| `snapshot_sha256` | string | SHA-256 hexadecimal en minúsculas del manifiesto; debe coincidir con el enviado. |
| `summary` | string | Resumen legible de la propuesta; no vacío. Sin secretos ni solución esperada. |
| `operations` | array | Al menos una operación; cada una se valida por separado. |

Cualquier UUID, revisión o hash distinto al pedido persistido invalida el ChangeSet completo: no se
publica ni parcialmente.

## 3. Operaciones

`operation` sólo admite `CREATE`, `MODIFY` o `DELETE`.

| Operación | `before_sha256` | `after_content` | Path en el snapshot |
|---|---|---|---|
| `CREATE` | `null` | Obligatorio y no vacío (`""` inválido; sólo espacios es un contenido válido). | **No** debe existir. |
| `MODIFY` | Obligatorio; SHA-256 del contenido en el snapshot. | Obligatorio; puede ser un archivo vacío (`""`). | Debe existir. |
| `DELETE` | Obligatorio; SHA-256 del contenido en el snapshot. | `null`. | Debe existir. |

Reglas adicionales:

- `path` es relativo, normalizado, no vacío, máximo 1000 caracteres, sin `..`, sin ruta absoluta
  (Unix o Windows), sin `//`, sin barra final y sin segmento `.git` en ninguna posición. `pom.xml`
  está permitido.
- No se repiten paths dentro del mismo ChangeSet.
- `before_sha256` y `sha256` son hexadecimales en minúsculas de 64 caracteres.
- En `MODIFY` y `DELETE`, `before_sha256` debe coincidir con el `sha256` del snapshot para ese
  `path`. Si no coincide, el ChangeSet es inválido.
- `after_content` es el contenido completo final del archivo. No es un diff ni un parche. Puede contener bloques markdown o fences como texto normal: la prohibición de markdown aplica al JSON exterior, no al contenido del archivo.
- LLM valida el schema y la coherencia del contexto. Prácticos vuelve a validar todos los límites
  propios, incluido `app.authoring.max-file-bytes` (65536 bytes por defecto) sobre `after_content`.
- El manifiesto de entrada del pedido admite hasta 100 archivos y 262144 bytes UTF-8 sumados de
  `content`; un exceso responde `400 validation_error` antes de encolar.
- `max-file-bytes` es una **cota de validación** de Prácticos, no el tamaño que la generación puede
  garantizar. El presupuesto de salida de `AUTHORING` se configura en
  `llm.authoring.max-output-tokens` (8192 por defecto; debe ser positivo) y se envía al proveedor;
  si no alcanza para un archivo completo, el modelo debe proponer archivos más pequeños o menos
  operaciones. No hay un tope artificial de 512 tokens para este flujo.

## 4. Rechazos que no publican ChangeSet

El pedido termina `FAILED`, sin ChangeSet parcial, cuando la salida del modelo:

- no es JSON o trae markdown/texto adicional;
- incluye un campo desconocido o le falta uno obligatorio;
- trae `schema_version` distinto de `1`;
- cambia `request_id`, `course_cohort_id`, `challenge_id`, `base_revision` o `snapshot_sha256`;
- usa una operación distinta de `CREATE`/`MODIFY`/`DELETE`;
- trae un `path` ilegal, duplicado o bajo `.git`;
- trae `before_sha256`/`after_content` incompatibles con la operación o con el snapshot;
- no cumple el schema por cualquier otro motivo.

El fallo seguro queda en `failure_code`/`failure_detail` del estado. Nunca se expone el prompt, la
respuesta cruda ni credenciales.

## 5. Relación con la aceptación

El ChangeSet es una **propuesta**. Prácticos:

1. Vuelve a validar schema, límites, paths y hashes.
2. Antes de aceptar, compara `base_revision` con `versionCommitSha` bajo lock. Si cambió, marca la
   propuesta `STALE` y no permite aceptarla.
3. Compara cada `before_sha256` con el contenido actual del buffer del profesor. Si no coincide, el
   archivo no se incorpora automáticamente.
4. En `ACCEPT`, devuelve al front los contenidos aceptados para actualizar Monaco y deja los buffers
   como cambios sin guardar. **No llama Git, no llama `syncTemplate` y no modifica el repositorio.**

El único camino que toca Git sigue siendo el botón preexistente de guardar cambios del editor.
