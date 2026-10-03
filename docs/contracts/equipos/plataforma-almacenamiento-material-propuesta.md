# Propuesta — almacenamiento compartido del material del curso (sesión de integración)

> **Estado: PROPUESTA de Tema 07 para la sesión de integración. No es contrato.** Complementa la
> [adenda de ingesta por referencia con Tema 02](tema-02-adenda-ingesta-rag-borrador.md) (preguntas
> P-1 a P-3). Todo lo marcado **(a confirmar)** necesita el acuerdo de plataforma o de Tema 02.
>
> - **Fecha:** 2026-10-03 · **Origen:** Taiga #3966, HU #3964 (LLM-EP09-H05).
> - **Laboratorio:** MinIO ya levanta en `compose.yaml` con este esquema
>   ([cómo probarlo](../../02-arquitectura-y-plataforma/07-laboratorio-integracion-local.md#minio-del-laboratorio-3966)).

## 1. Principio

La épica prohíbe binarios en la base de Tema 07: el PDF es de **Tema 02**, vive en un almacenamiento de
objetos y `llm-service` guarda solo **referencia + hash**
([doc 12 §4, opción A](../../03-capacidades-de-ia/rag-e-ingesta/01-almacenamiento-e-ingesta.md#4-minio--tu-idea-y-cuándo-se-justifica)).
El almacenamiento es **infraestructura de plataforma** (como el bus Kafka), no un servicio de un equipo.

## 2. Esquema de buckets

| Opción | Ventajas | Desventajas |
|---|---|---|
| **A. Un MinIO de plataforma, un bucket por servicio dueño del dato** (propuesta) | Dueño claro: cada bucket es de un servicio, como cada base. Las políticas, el versionado, la retención y el ciclo de vida se configuran por dueño, sin afectar a otros. Una credencial de lectura cubre un bucket entero, sin reglas por prefijo. Coincide con doc 12 §4 ("un bucket por servicio"). | Un bucket más por cada servicio que guarde binarios (pocos). |
| B. Un bucket compartido con prefijo por servicio | Un solo bucket que operar. | El versionado y la retención valen para todos los servicios a la vez. Cada credencial depende de condiciones por prefijo, que son más fáciles de configurar mal y dejan ver datos de otro servicio. |
| C. Cada equipo levanta su MinIO | — | Doce instancias que operar y respaldar; la lectura cruzada exige red y credenciales entre stacks. Descartada en doc 12 §4. |

**Propuesta: A.** Para este caso, el bucket del material es de Tema 02: nombre de ejemplo
**`courses-material`** (a confirmar). Tema 07 **no tiene bucket propio** porque no guarda binarios.

## 3. Credenciales

| Quién | Permisos sobre `courses-material` | Notas |
|---|---|---|
| `courses-service` (Tema 02) | Lectura y escritura | Sube, versiona y retira material. |
| `llm-service` (Tema 07) | **Solo lectura**: `s3:GetObject`, `s3:GetObjectVersion`, `s3:ListBucket`, `s3:ListBucketVersions`, `s3:GetBucketLocation` | Sin `PutObject` ni `DeleteObject`. En el lab, usuario `llm-service-readonly` con la política [`lab/minio/llm-readonly-policy.json`](../../../lab/minio/llm-readonly-policy.json). |
| Admin de plataforma | Root | Solo plataforma; nunca en un servicio. |

Las credenciales reales las emite plataforma y llegan por variables de entorno o un gestor de secretos
(a confirmar). **Nunca se versionan**: en el repo solo hay valores de ejemplo del laboratorio
(`.env.example`).

## 4. Convención de keys

```
templates/{courseTemplateId}/materials/{materialId}/v{version}/{fileName}     ← si B-7 = template (propuesta)
cohorts/{courseCohortId}/materials/{materialId}/v{version}/{fileName}         ← si B-7 = cohorte, o material propio de una cohorte
```

- **B-7 sigue abierta** ([02 — Decisiones](../../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md)):
  Tema 07 recomienda el **template** (el material se reutiliza entre cohortes), con `cohorts/…` solo para
  material propio de una cohorte. El primer segmento de la key depende de esa decisión.
- `materialId` y `version` son los del payload de la adenda (§2): la key sale de los mismos datos que
  viajan en el evento o en el pedido.
- `fileName` es el nombre original (para mostrarlo en las citas) y no forma parte de la identidad.
- Cada versión es una **key nueva**: nunca se sobrescribe la key de una versión ya publicada (a confirmar).
  Además el bucket tiene **versionado activado**, así que la referencia puede fijar el `versionId` exacto.

## 5. Integridad: si el objeto se borra o cambia

| Situación | Qué detecta Tema 07 | Qué hace |
|---|---|---|
| Lectura normal | SHA-256 de lo descargado = `contentHash` del payload (en el lab también va como metadata `X-Amz-Meta-Content-Sha256`) | Indexa. |
| El objeto **cambió** después de publicado (otro contenido en la misma key) | El hash no coincide | No indexa: `HASH_MISMATCH` (adenda §3). Si se pidió un `versionId`, se lee esa versión y el cambio no afecta. |
| El objeto **se borró** antes de indexar | `NoSuchKey` / `NoSuchVersion` | No indexa: `OBJECT_NOT_FOUND`. |
| El objeto se borró **después** de indexar | No se relee | Los fragmentos ya indexados siguen hasta que llegue el retiro explícito (`COURSE_MATERIAL_RETIRED`, adenda §6). Para auditar el origen, Tema 02 no debería borrar versiones referenciadas antes del retiro (a confirmar: política de retención). |
| Nueva versión | `version` mayor y otro hash | Se indexa la nueva y la anterior se retira de la búsqueda (adenda §6). |

## 6. Para acordar

### Con plataforma
1. ¿Hay un MinIO/S3 **compartido** de plataforma y quién lo opera? (a confirmar)
2. Esquema de buckets: **un bucket por servicio dueño** (propuesta) o uno compartido con prefijos. (a confirmar)
3. **Imagen y versión** de MinIO: las imágenes oficiales `minio/minio` y `quay.io/minio` dejaron de estar
   disponibles públicamente; el lab usa `bitnamilegacy/minio:2025.5.24` (MinIO sin actualizaciones). Para
   un entorno compartido hace falta una imagen mantenida o un S3 equivalente. (a confirmar)
4. Emisión y rotación de credenciales por servicio, y cómo llegan al contenedor (variables o gestor de
   secretos). (a confirmar)
5. Endpoint interno (nombre de red) y si el acceso va por la red `tpi-platform`; sin exponer puertos a
   internet (regla de plataforma). (a confirmar)
6. Versionado activado y política de retención y ciclo de vida del bucket. (a confirmar)
7. Backups del almacenamiento: el material es irreemplazable si nadie más lo tiene. (a confirmar)

### Con Tema 02
1. **B-7:** ¿template o cohorte? Define el primer segmento de la key. (a confirmar)
2. Nombre del bucket (`courses-material` es de ejemplo). (a confirmar)
3. Convención de keys de §4 y "una versión = una key nueva, nunca sobrescribir". (a confirmar)
4. Que el `contentHash` (SHA-256) viaje en el payload y, si pueden, también como metadata del objeto. (a confirmar)
5. No borrar versiones referenciadas antes de emitir el retiro. (a confirmar)
6. Cómo nos pasan la referencia: bucket+key(+versionId) con credencial de solo lectura (esta propuesta) o
   URI prefirmada (adenda P-2). (a confirmar)
