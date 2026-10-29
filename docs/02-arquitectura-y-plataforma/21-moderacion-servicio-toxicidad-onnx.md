# Moderación: servicio de toxicidad ONNX (proveedor externo)

> **Fecha:** 2026-10-29 · **Estado:** implementado en `feature/onnx-toxicity-classifier`, apagado por defecto
> **Relacionado:** [`15-moderacion-vista-general.md`](15-moderacion-vista-general.md),
> [`19-moderacion-orden-de-proveedores.md`](19-moderacion-orden-de-proveedores.md),
> [`14-api-keys-vault-y-modelos-por-curso.md`](14-api-keys-vault-y-modelos-por-curso.md)

---

## 1. Qué es y dónde vive

El clasificador de toxicidad **no corre dentro de `llm-service`**. Es un mini-servicio aparte, con su propio
repositorio y su propio despliegue en Azure: `llm-service` solo lo llama por HTTPS, así que el servidor de
`llm-service` no guarda el archivo del modelo ni lo carga en memoria.

| | |
|---|---|
| Repositorio del servicio | [`412139-Chachagua/tpi-llm-ONNX-multilingual-toxicity-small`](https://github.com/412139-Chachagua/tpi-llm-ONNX-multilingual-toxicity-small) (rama `develop`) |
| Modelo | `Horizon-Labs/multilingual-toxicity-small` (Apache-2.0), exportado a ONNX, revisión fijada `01adcc628a33848569816d4851a38544c321b92c` |
| Qué devuelve | Siete probabilidades independientes en [0, 1]: `toxicity`, `severe_toxicity`, `obscene`, `threat`, `insult`, `identity_attack`, `sexual_explicit` |
| Qué **no** hace | No decide bloquear, aprobar ni dejar pendiente: eso lo decide la moderación de `llm-service` |
| Documentación propia | `docs/api.md` (contrato), `docs/model.md` (modelo, hashes, licencia), `docs/azure-runbook.md` y `docs/deployment.md` (despliegue), `docs/docker.md`, `docs/postman/` |

## 2. Contrato v1 del servicio (resumen)

El contrato completo está en `docs/api.md` del repositorio del servicio.

| Método | Ruta | Clave | Uso |
|---|---|---|---|
| `POST` | `/api/v1/toxicity/classify` | Sí (`X-API-Key`) | Clasifica un texto |
| `GET` | `/health/live` | No | Proceso vivo |
| `GET` | `/health/ready` | No | Modelo cargado |

- Pedido: `{"text": "..."}`. `text` debe ser un string no vacío de hasta **5000 caracteres**; solo se leen los primeros
  **256 tokens**.
- Respuesta 200: `{"model":"multilingual-toxicity-small","scores":{...las siete...}}`.
- Errores (`{"error","message"}`, sin trazas): 400 `invalid_request`, 401 `unauthorized`, 413 `text_too_long`,
  503 `service_busy` (saturado), 500 `inference_failed` / `internal_error`.
- Sin estado: cada llamada es independiente. El servicio no registra los textos.

## 3. Despliegue en Azure

Resumen de lo ejecutado según el runbook del servicio (`docs/azure-runbook.md`), que tiene los comandos paso a paso.

- **Servicio:** Azure Container Apps, plan Consumption, **1 vCPU / 2 GiB** por réplica, grupo `rg-tpi-llm-toxicity`,
  app `tpi-llm-toxicity`.
- **Región:** `chilecentral`. La suscripción (Azure for Students) tiene una política de regiones permitidas: solo
  `southafricanorth`, `chilecentral`, `northcentralus`, `canadacentral` y `mexicocentral`. Crear un recurso en otra región
  (por ejemplo `eastus`) falla con `RequestDisallowedByAzure`.
- **Imagen con el modelo adentro** (`Dockerfile.azure`): descarga el modelo con revisión fija y verifica su SHA-256 durante el
  build. Se construye en un equipo local (linux/amd64) y se sube con `docker push` al registro (ACR Basic), porque
  `az acr build` no funciona en `chilecentral`. La app descarga la imagen con una identidad administrada con permiso `AcrPull`.
- **Acceso:** ingress HTTPS externo (HTTP redirige con 301). La API key es un **secreto de Container Apps** referenciado por la
  variable `TOXICITY_API_KEY`; nunca va en la imagen ni en un repositorio.
- **Sondas:** `deploy/azure/probes.yaml` (arranque y disponibilidad sobre `/health/ready`, vida sobre `/health/live`).
- **Réplicas:** hoy mínimo 0 y máximo 1. Está previsto pasar a mínimo 1 para dejar el servicio siempre encendido.
- **Costo estimado** (cálculo propio del runbook, sin Log Analytics ni transferencia): ~6,5 USD/mes con escala a cero y uso
  de pruebas; ~34 USD/mes con 1 réplica siempre encendida y casi en reposo; ~101 USD/mes con 1 réplica siempre activa.

La URL del servicio no se escribe acá: se obtiene en Azure Cloud Shell con

```bash
az containerapp show -n tpi-llm-toxicity -g rg-tpi-llm-toxicity --query properties.configuration.ingress.fqdn -o tsv
```

## 4. Comportamiento que condiciona la integración

| Aspecto | Qué pasa | Fuente |
|---|---|---|
| Arranque en frío | Con 0 réplicas mínimas, la primera llamada tras un rato sin tráfico tarda **11 a 13 s** | Medido contra Azure (10,9 s, 11,0 s y 13,0 s) |
| Latencia en caliente | Clasificación real con mediana **~800 ms** (máx. ~1000 ms); sin inferencia, ~700 ms | Medido desde una máquina de desarrollo, no desde el servidor de `llm-service` |
| Concurrencia | Hasta 4 inferencias simultáneas y 1 réplica; por encima responde 503 | Configuración del servicio |
| Disponibilidad | Sin alta disponibilidad: una sola réplica | Configuración del servicio |

Con el presupuesto del chat (1800 ms por proveedor, 2100 ms en total), una llamada en frío siempre falla en vivo y el router pasa
al siguiente proveedor; la cola de re-moderación sí puede esperarla.

## 5. Cómo se integra en `llm-service`

### Piezas

| Pieza | Qué hace |
|---|---|
| `moderation/infrastructure/classifier/ToxicityOnnxAdapter` | Clasificador de moderación (`providerId` `onnx-toxicity`). Manda **solo el candidato**, sin contexto ni ids, con `X-API-Key`. Reduce las siete probabilidades a un score y una categoría |
| `ToxicityOnnxMissingKeyWarning` | Avisa en el log si se enciende sin API key |
| `ModerationClassifierKind.ONNX_TOXICITY` | Reconoce el modelo por el fragmento `multilingual-toxicity` del id |
| `ModerationGatewayProviders` | Clave propia de breaker y costo en el AI Gateway: `onnx-toxicity-moderation` (más `-batch` y `-queue`) |
| Módulo `provider-onnx-toxicity` | Proveedor del SPI para darlo de alta desde Back Office (ver §5.3) |

### 5.1 Cómo forma el score

- `CATEGORY_MAX` (por defecto): el mayor de `threat`, `sexual_explicit`, `identity_attack`, `insult` y `severe_toxicity`.
  `obscene` no entra: en español rioplatense la grosería es habitual y no es agresión por sí sola.
- `GLOBAL_TOXICITY`: la probabilidad `toxicity`.
- Categoría pública: `insult` e `identity_attack` → `OFFENSIVE`; `threat` → `THREAT`; `sexual_explicit` → `SEXUAL`;
  `severe_toxicity` → `OTHER`. El modelo **no** tiene categorías de autolesión, violencia ni acoso: esos casos los tienen que
  cubrir los otros proveedores y los detectores deterministas.
- La severidad sale de los umbrales del proveedor (`llm.moderation.severity.providers.onnx-toxicity`). **Hoy no están
  calibrados** y rige `default` (0,50 / 0,85). Con una política de moderación activa en la base, el YAML no rige: los umbrales
  hay que cargarlos en la versión de política.

### 5.2 Encenderlo por variables de entorno

| Variable | Valor |
|---|---|
| `LLM_MODERATION_ONNX_TOXICITY_ENABLED` | `true` (por defecto `false`) |
| `LLM_MODERATION_ONNX_TOXICITY_URL` | `https://<fqdn-de-la-app>` (HTTPS obligatorio; HTTP solo hacia `localhost`) |
| `LLM_MODERATION_ONNX_TOXICITY_API_KEY` | La key del servicio, desde el gestor de secretos del servidor |
| `LLM_MODERATION_ONNX_TOXICITY_SCORE_MODE` | `CATEGORY_MAX` o `GLOBAL_TOXICITY` |
| `LLM_MODERATION_ROUTING_ORDER` | Opcional. Si el ONNX no figura, queda **al final**, como último respaldo |

Por este camino la key vive en el entorno del servidor, no en el Vault: sirve para probar, pero es transitorio.

Una configuración incompleta o mal escrita no impide que arranque el servicio:
- sin key, o con una URL que falta o no es HTTPS, el proveedor no se registra y queda un aviso en el log;
- un `SCORE_MODE` o `FLAG_FLOOR` que no se reconoce usa el valor por defecto, con un aviso (acepta minúsculas y coma decimal).

### 5.3 Darlo de alta desde Back Office

1. Nueva credencial con el proveedor **«Toxicidad ONNX (moderación)»**: URL base y API key. La key se guarda en el Vault
   (`secret/tpi/g03/llm-providers/...`) por el alta normal; no hace falta operar el Vault a mano.
2. El alta prueba la key con una clasificación mínima (hasta 20 s: cubre el arranque en frío y queda por debajo del corte de
   25 s del API Gateway; si vence, no se guarda nada). Una key incorrecta, o una URL que no responde como este servicio,
   rechaza el alta con 422. Los espacios o el salto de línea al final de la key pegada se quitan solos.
3. Registrar el modelo `multilingual-toxicity-small` (queda como tipo `moderation`).
4. Elegirlo en el desplegable de la moderación social, en la posición deseada. **Ponerlo primero no se recomienda**: el router
   toma el primer veredicto, y lo que este modelo no detecta saldría como `ALLOW` sin consultar a los demás.

### 5.4 Errores

Un error del servicio nunca se convierte en un resultado limpio: el adapter lo relanza y el router pasa al siguiente proveedor
o deja el mensaje `PENDING`.

| Respuesta del servicio | Qué hace `llm-service` |
|---|---|
| 200 válido | Score y categoría |
| 200 con JSON inválido o scores fuera de [0, 1] | Falla (respuesta inválida) |
| 400, 401, 404, 413, 429, 5xx, timeout, corte de conexión | Falla; un 401 además suma a `moderation_provider_unauthorized_total{provider="onnx-toxicity"}` |

Los logs registran proveedor, latencia y status: nunca el texto ni la key.

## 6. Rotar la API key

1. En Azure, el dueño del servicio genera una key nueva (por ejemplo con `openssl rand -base64 32` en Cloud Shell) y
   actualiza el secreto de la Container App.
2. En `llm-service`, actualizarla donde esté cargada: en Back Office con la acción **rotar** de la credencial (la app escribe la
   versión nueva en el Vault y la toma en unos 30 s, sin redeploy), o en la variable `LLM_MODERATION_ONNX_TOXICITY_API_KEY`
   con un redeploy.

## 7. Pendiente

- Calibrar los umbrales del proveedor (y cargarlos en la política activa si existe).
- Pasar a mínimo 1 réplica para evitar el arranque en frío.
- Medir la latencia y el tiempo de conexión desde el servidor de `llm-service` (el cliente HTTP de los clasificadores limita
  la conexión TCP a 200 ms).
- Verificar el alta de punta a punta desde Back Office y que su formulario muestre el proveedor nuevo.
