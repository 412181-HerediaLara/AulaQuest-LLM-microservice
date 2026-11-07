# SDD — Vista previa del PDF de los manuales de ayuda

> **Estado:** IMPLEMENTADO en la rama `feature/rag-manuales-ayuda`, pendiente de validación final
> (gate `./mvnw verify`) y de revisión. **Fecha:** 2026-11-06 · **Servicio:** `llm-service` (Tema 07)
> **Extiende:** [`12-sdd-rag-manuales-ayuda.md`](12-sdd-rag-manuales-ayuda.md) (§7, tabla de API).
> **Carga asíncrona (2026-11-07):** la vista previa también sirve para revisar el PDF **antes de publicar**
> desde el navegador (sin backend) y, ya subido, con `GET /help/manuals/{id}/file` (funciona en `INDEXING`).
> **Pedido del usuario:** que el super admin pueda ver el PDF cargado, simplemente para leerlo.

## 1. Problema

Hoy la consola `/platform/help-manuals` lista metadatos de cada manual (versión, estado, páginas,
chunks), pero el PDF original no se puede ver. El archivo está guardado en
`llm.help_manuals.pdf_bytes`, sin ningún endpoint que lo devuelva. El super admin no puede
comprobar qué subió ni leerlo.

## 2. Decisión

Agregar **un endpoint de solo lectura** que devuelve el PDF original para mostrarlo en línea.

Alcance acordado: **solo el PDF original**, para quien tiene `llm.help-manual.read`
(`PLATFORM_SUPER_ADMIN`). No se muestra el texto extraído ni los chunks.

Fuera de alcance: vista del texto indexado, descarga con otro nombre, vista previa para roles de
organización (los manuales son catálogo global gestionado por la plataforma, SDD 12 §2 D13).

## 3. Contrato

| Método y ruta | Permiso | Respuesta |
|---|---|---|
| `GET /api/llm/v1/help/manuals/{id}/file` | `llm.help-manual.read` | `200 application/pdf` con los bytes del PDF |

Cabeceras de la respuesta 200:
- `Content-Type: application/pdf`
- `Content-Disposition: inline; filename*=UTF-8''<nombre original>`
- `X-Content-Type-Options: nosniff`

Errores (RFC 7807 `ProblemDetail`, sin stacktrace):
- `401` sin identidad · `403` sin el permiso, o cuenta que no es de persona (token de servicio)
- `404` el `id` no existe

El `{id}` es el mismo UUID que devuelve `GET /help/manuals`. Aplica a cualquier estado
(`ACTIVE`, `FAILED`, `INDEXING`; `RETIRED` solo en datos previos), así se puede revisar también un
intento que falló al indexar o uno que todavía se está indexando.

Es un cambio **solo aditivo** al contrato v1 (ruta nueva), compatible hacia atrás. Declarado en
`docs/contracts/llm-service.openapi.yaml` como `previewHelpManual`.

## 4. Diseño

- **Controller** (`HelpManualController.previewManual`): `@RequirePermission("llm.help-manual.read")`
  con `legacyRoles` iguales a los de `listManuals`; exige cuenta de persona
  (`GatewayUserSupport.requireHumanAccount()`); arma `Content-Disposition` con
  `ContentDisposition.inline()` para codificar bien nombres con tildes o espacios.
- **Servicio** (`HelpManualAdminService.getForPreview(id)`): busca el manual y lanza
  `HelpManualNotFoundException` (mapeada a 404 por `ApiExceptionHandler`) si no existe.
- **Sin migración:** `findById` ya trae `pdf_bytes`. No hay cambios de base de datos.
- **Sin tocar el pipeline RAG:** lectura pura, no reindexa ni cambia estado.
- Los handlers no son `final` (requisito del proxy del starter de authz).

## 5. Seguridad

- Lo protege el mismo permiso de plataforma que el listado. Ningún alumno, docente, gestor ni
  administrador de organización lo recibe por `default_packs`.
- `nosniff` evita que el navegador reinterprete el contenido; `inline` solo lo muestra.
- El PDF lo carga la plataforma y se valida al subir (firma `%PDF`, tamaño); no se sirve contenido
  elegido por usuarios finales.
- No hay datos de organización: el catálogo es global (`organization_id NULL`).
- El permiso ya está en la matriz `develop-route-roles.tsv` (fila `previewManual`) y no requiere
  código nuevo en `registry/services.yml`: reutiliza `llm.help-manual.read` del SDD 12 §5.1.

## 6. Pruebas

Unitarias (agregadas):
- `HelpManualControllerTest.previewManualReturnsInlinePdf`: 200, bytes idénticos, `application/pdf`,
  disposición inline y nombre de archivo.
- `HelpManualControllerTest.previewManualPropagatesNotFound`: `404` vía excepción de dominio.
- `HelpManualAdminServiceTest.getForPreviewReturnsManualWithBytes` y `getForPreviewFailsWhenMissing`.

Actualizados por la ruta nueva: inventario de `AllEndpointsRequireIdentityIT` (+1 ruta) y matriz de
rutas/permisos.

Integración (`HelpManualPreviewIT`, filtro de seguridad real, 7 casos): PDF inline con sus
cabeceras y bytes exactos; rol sin acceso → 403; token de servicio → 403; id inexistente → 404;
listado con metadatos sin tocar el PDF; `AUTHZ_MODE=on` con organización respeta el permiso
(concedido → 200, revocado → 403); `on` sin organización → 403 (ver §7.4).

## 7. Observaciones (no tocadas, a decidir)

1. **Resuelto:** `JdbcHelpManualRepository.findAll` ya no trae `pdf_bytes` (devuelve `''::bytea`);
   el PDF solo se lee en `findById`, que usa la vista previa.
2. Gateway/Nginx: no se verificó si agregan `X-Frame-Options` o una CSP que impida embeber el PDF en
   un `<iframe>`/`<object>`. El Gateway no está en este checkout. Ver §8 del mensaje al frontend.
3. Como todo el feature, el endpoint depende de que el Gateway enrute a una cuenta de plataforma
   sin `X-Organization-Id` (SDD 12, §5.1 y §15.1, pregunta abierta con Identidad).

## 8. Mensaje para el equipo de Frontend

> **Asunto:** Vista previa del PDF de manuales de ayuda — endpoint nuevo
>
> Hola. Para la pantalla `/platform/help-manuals` (solo `PLATFORM_SUPER_ADMIN`) sumamos un endpoint
> para ver el PDF que se subió.
>
> **Endpoint**
> `GET /api/llm/v1/help/manuals/{id}/file`
> - `{id}` es el `id` de cada item de `GET /api/llm/v1/help/manuals`.
> - Permiso: `llm.help-manual.read` (el mismo que el listado; la capability `manageHelpManuals` ya lo cubre).
> - Responde `200` con `Content-Type: application/pdf` y `Content-Disposition: inline`.
> - Errores en `ProblemDetail`: `401`, `403`, `404` (el manual no existe).
> - Funciona con cualquier estado (`ACTIVE`, `RETIRED`, `FAILED`, `INDEXING`).
>
> **Qué hay que hacer**
> 1. En la tabla de manuales, agregar una acción **"Ver"** por fila (también en versiones retiradas
>    o fallidas).
> 2. **No usar `<iframe src="/api/...">` ni `<a href>` directo**: la request necesita el token y los
>    headers del Gateway, que el navegador no manda en una navegación. Hacer el pedido con
>    `HttpClient` y `responseType: 'blob'`, crear `URL.createObjectURL(blob)` y mostrarlo en un
>    modal o panel con `<iframe>`/`<object type="application/pdf">` (o abrirlo en una pestaña
>    nueva con `window.open(url)`).
> 3. Sanitizar la URL del blob con `DomSanitizer.bypassSecurityTrustResourceUrl` solo para ese blob,
>    y **liberarla con `URL.revokeObjectURL`** al cerrar el modal o destruir el componente.
> 4. Estados de UI: spinner mientras carga; en `404` mostrar "El manual ya no existe" y refrescar
>    el listado; en `403`/`401` seguir el manejo común de errores; cualquier otro error, banner
>    genérico con `err.error?.detail`.
> 5. Si el navegador no puede embeber el PDF (política de frames del Gateway/Nginx), usar el
>    fallback de abrirlo en pestaña nueva. Avísennos si ven bloqueos de `X-Frame-Options` o CSP.
>
> **Contrato:** `docs/contracts/llm-service.openapi.yaml`, operación `previewHelpManual`.
> **Disponibilidad:** rama `feature/rag-manuales-ayuda`; sale junto con el resto de `/help/**`.
> No cambia ningún endpoint existente.

## 9. Hallazgo bloqueante para `AUTHZ_MODE=on` (aplica a todo `/help/manuals`)

`authz-starter-boot3` 0.2.0 solo considera válida una identidad humana con **usuario y organización**.
Una cuenta `PLATFORM_SUPER_ADMIN` (sin `X-Organization-Id`) recibe `missing_context` y se deniega en modo
`on` aunque tenga `llm.help-manual.read` con `scope: platform`. En modo `off` pasa por `legacyRoles`.
Lo reproduce `HelpManualPreviewIT.onModeDeniesAnAccountWithoutOrganizationEvenWithThePermission`.
Afecta también a la carga y al retiro. No se resuelve en este servicio: requiere que Identidad/Plataforma
definan cómo operan las cuentas de plataforma (SDD 12, §15.1 y §15.2) o una versión del starter que lo
admita. Mientras tanto el feature funciona con `AUTHZ_MODE=off` (default actual).
