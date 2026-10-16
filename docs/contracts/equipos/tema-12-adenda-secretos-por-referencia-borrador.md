# Adenda (borrador) — Credenciales de proveedor LLM por referencia a vault (Tema 07 ↔ Tema 12)

> **Reemplazado en la etapa 2 por [ADR-027](../../00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md) (2026-10-14).**
> Quien escribe en el Vault de la plataforma es `llm-service`, no Tema 12: la política del Vault
> solo deja escribir en `secret/tpi/g03/*` al AppRole de G03. El front carga las keys a través del
> Gateway (`/api/llm/**`). Lo que sigue queda como antecedente.

> **Estado: BORRADOR, no vigente (actualizado el 2026-10-10).** Este documento **no** modifica el
> OpenAPI ni el contrato consolidado [`tema-12-backoffice-admin.md`](tema-12-backoffice-admin.md).
> Se organiza en dos etapas:
>
> | Etapa | Qué | Estado |
> |---|---|---|
> | **1 — vigente** | Back Office envía `secrets.apiKey` (`writeOnly`) una vez; `llm-service` la cifra (AES-256-GCM, `LLM_CREDENTIALS_MASTER_KEY`) y la devuelve enmascarada. Payload: `provider_key`, `display_name`, `configuration`, `secrets.apiKey`. | En producción; es lo que rige. |
> | **2 — Sprint 3, sin aprobar** | Referencia a vault (`secret_ref`): lo que describen las secciones 1 en adelante. Depende de que T01 defina el camino del vault (sidecar de Vault Agent o cliente en runtime), de PAR-14 (dependencia síncrona nueva hacia Back Office, a evaluar aparte) y de eventos en `llm.events` (hoy no hay publicador: Back Office consulta por polling). | Propuesta; nada de esto está implementado. |
>
> El resto del documento describe únicamente la **etapa 2**. Los puntos marcados 🔴 los confirma
> Tema 12 (y quien opere el vault).

## 1. Problema

Hoy la API key del proveedor LLM viaja una vez desde Tema 12 hacia `llm-service` (`secrets.apiKey`,
`writeOnly`) y queda **cifrada en la base de Tema 07** con AES-256-GCM, bajo
`LLM_CREDENTIALS_MASTER_KEY`. Funciona, pero:

- el secreto pasa por la API y queda copiado en una segunda base;
- toda la seguridad depende de una clave maestra de entorno;
- rotar una key obliga a crear una credencial nueva y deshabilitar la anterior.

## 2. Propuesta

El secreto vive **solo en el vault**. Tema 12 lo escribe ahí y registra en Tema 07 una
**referencia**. Tema 07 lo lee del vault al invocar al proveedor.

```
Admin ─▶ Tema 12 ──(escribe el secreto)──────────────▶ Vault
              │
              └─(API Gateway, /api/llm/**)─▶ Tema 07   secret_ref = "vault://llm/groq"
                                                │
                                                └──(lee al invocar, caché corta)──▶ Vault
                                                │
                                                └──▶ Proveedor LLM (vía AI Gateway M1)
```

Reglas:

| # | Regla |
|---|---|
| 1 | El valor de la key **nunca** viaja por la API de Tema 07 en este modo. |
| 2 | Tema 07 **no llama a Tema 12** para obtener secretos; lee del vault con su propia identidad. |
| 3 | Tema 12 escribe y rota el secreto en el vault; Tema 07 solo tiene permiso de **lectura** sobre su path. |
| 4 | Toda comunicación Tema 12 → Tema 07 sigue por el API Gateway, con los scopes y el rol ADMIN vigentes. |
| 5 | La referencia no es un secreto, pero no se registra en eventos ni en logs más allá del nombre lógico. |

## 3. Cambio de contrato HTTP

Solo cambia el cuerpo de `POST /api/llm/admin/provider-credentials`. Los scopes, `Idempotency-Key`,
errores RFC 7807 y `snake_case` no cambian.

**Request — modo nuevo (referencia):**

```json
{
  "provider_key": "groq",
  "display_name": "Groq producción",
  "configuration": { "baseUrl": "https://api.groq.com/openai/v1" },
  "secret_ref": "vault://llm/groq"
}
```

**Request — modo vigente (se mantiene durante la transición):**

```json
{
  "provider_key": "groq",
  "display_name": "Groq producción",
  "configuration": { "baseUrl": "https://api.groq.com/openai/v1" },
  "secrets": { "apiKey": "gsk_..." }
}
```

| Campo | Regla |
|---|---|
| `secret_ref` | Opcional. Excluyente con `secrets`: enviar ambos → `422`. |
| `secrets` | Opcional, `writeOnly`. Excluyente con `secret_ref`. |
| ninguno de los dos | `422`. |

**Response `201`:** igual que hoy, más `secret_source` (`"vault"` o `"local"`). Nunca devuelve el
secreto; con referencia, la máscara indica el origen (p. ej. `vault://llm/groq`).

**Errores nuevos o precisados**

| Código | Cuándo |
|---|---|
| `422` | `secret_ref` con formato inválido, o `secret_ref` y `secrets` a la vez. |
| `422` | El secreto referenciado no existe o Tema 07 no puede leerlo al validar la credencial. |
| `503` | El vault no responde al validar o al invocar. Tema 07 no devuelve detalle del vault. |

Los endpoints `test-model`, `discover-models`, `deployments`, activación y chat **no cambian**:
resuelven el secreto internamente según el origen de la credencial.

## 4. Rotación

| Modo | Cómo se rota |
|---|---|
| `vault` | Tema 12 escribe la nueva versión en el vault. Tema 07 la toma al vencer su caché (TTL corto). No hay llamada a Tema 07. |
| `local` (vigente) | Crear una credencial nueva y deshabilitar la anterior (`DELETE /provider-credentials/{id}`). |

🔴 **Decisión abierta:** si hace falta invalidar la caché de inmediato, Tema 12 publicaría un evento
de rotación por Kafka (nunca HTTP directo entre servicios). Si el TTL es corto, no hace falta.

## 5. Qué pide cada equipo

**Tema 12**
1. Escribir y rotar el secreto en el vault y obtener la referencia. 🔴
2. Enviar `secret_ref` en lugar de `secrets` al registrar la credencial.
3. Tratar `503` en el alta (vault caído) con reintento manual, sin reenviar la key por la API.

**Tema 07 (`llm-service`)**
1. Aceptar `secret_ref` en el alta y validar que se pueda leer el secreto.
2. Resolver el secreto del vault al invocar, con caché de TTL corto.
3. Mantener el modo `secrets` local mientras haya credenciales existentes.
4. Actualizar OpenAPI y este contrato al aceptarse la adenda.

**Plataforma / quien opere el vault** 🔴
1. Confirmar que existe un vault accesible desde ambos servicios (hoy no está implementado en este
   repo; ver SPIKE #3576).
2. Definir el formato de la referencia y la política de acceso (escritura Tema 12, lectura Tema 07).
3. Definir la autenticación de `llm-service` ante el vault (identidad del servicio, no una clave
   estática adicional).

## 6. Fuera de alcance

- Los clasificadores de moderación (`LLM_MODERATION_*_API_KEY`) siguen leyendo su key del entorno;
  migrarlos es un cambio aparte.
- No cambia el AI Gateway M1 ni la selección de modelos.
- No se define el producto de vault concreto: esta adenda fija solo el contrato entre servicios.

## 7. Compatibilidad hacia atrás

El modo `secrets` se mantiene, por lo que ningún consumidor actual se rompe. Una credencial existente
sigue funcionando sin cambios; migrarla a vault implica registrar una nueva con `secret_ref` y
deshabilitar la anterior.

## 8. Cómo se valida cuando se acepte

| Escenario | Esperado |
|---|---|
| Alta con `secret_ref` válido | `201`, `secret_source = "vault"`, sin secreto en la respuesta |
| Alta con `secret_ref` y `secrets` | `422` |
| Alta con `secret_ref` inexistente | `422` |
| Vault caído al invocar | `503` controlado, sin filtrar detalle, sin reintentos que dupliquen uso |
| Rotación en el vault | La próxima invocación tras el TTL usa la versión nueva |
| Credencial en modo `local` existente | Sin cambios de comportamiento |
