import { HttpContextToken, HttpResponse, type HttpInterceptorFn } from '@angular/common/http';
import { map } from 'rxjs';

/**
 * Excluye una request de la conversión de casing (en ambos sentidos). Para
 * contratos cuyo cuerpo ya está fijado en camelCase, como `POST /lab/login`
 * con `{ personaId }`.
 */
export const WIRE_CASE_PASSTHROUGH = new HttpContextToken<boolean>(() => false);

/**
 * El backend serializa JSON en snake_case (Jackson `@JsonProperty`); los
 * modelos TypeScript del Workbench están en camelCase. En vez de repetir la
 * conversión endpoint por endpoint (fuente del bloqueo encontrado en la
 * auditoría de sprint 1: creación/autosave de rúbricas y alta de casos de
 * Golden Set fallaban con 400 por esta sola razón), se transforma una vez acá.
 *
 * Convierte nombres de propiedades de DTO, pero conserva las claves dentro de
 * mapas de dominio.
 */

function hasLowercase(value: string): boolean {
  return /[a-z]/.test(value);
}

function camelToSnakeKey(key: string): string {
  if (!hasLowercase(key)) {
    return key;
  }
  return key.replace(/([a-z0-9])([A-Z])/g, '$1_$2').toLowerCase();
}

function snakeToCamelKey(key: string): string {
  if (!key.includes('_')) {
    return key;
  }
  return key.replace(/_([a-zA-Z0-9])/g, (_match, char: string) => char.toUpperCase());
}

/**
 * Mapas de forma libre cuyas claves las define el adaptador del proveedor
 * (p.ej. `secrets.apiKey`, `configuration.baseUrl`): son datos, no propiedades,
 * y el backend las lee tal cual. Convertirlas a snake_case rompía el alta de
 * credenciales con 422 (`apiKey` salía como `api_key`).
 */
const OPAQUE_VALUE_KEYS: ReadonlySet<string> = new Set([
  'secrets', 'configuration', 'referenceScores', 'reference_scores',
  'scoreJustifications', 'score_justifications', 'dimensionErrors', 'dimension_errors',
  'components', 'metadata'
]);
const PRESERVED_PROPERTY_KEYS: ReadonlySet<string> = new Set(['challengeContext']);

function transformKeysDeep(
  value: unknown,
  convertKey: (key: string) => string
): unknown {
  if (Array.isArray(value)) {
    return value.map((item) => transformKeysDeep(item, convertKey));
  }
  if (value !== null && typeof value === 'object' && !(value instanceof Date)) {
    const result: Record<string, unknown> = {};
    for (const [key, val] of Object.entries(value as Record<string, unknown>)) {
      const outputKey = PRESERVED_PROPERTY_KEYS.has(key) ? key : convertKey(key);
      result[outputKey] =
        OPAQUE_VALUE_KEYS.has(key) || PRESERVED_PROPERTY_KEYS.has(key)
          ? val
          : transformKeysDeep(val, convertKey);
    }
    return result;
  }
  return value;
}

function isPlainJsonBody(body: unknown): boolean {
  return (
    body !== null &&
    typeof body === 'object' &&
    !(body instanceof FormData) &&
    !(body instanceof Blob) &&
    !(body instanceof ArrayBuffer)
  );
}

/**
 * Debe ir DESPUÉS de `mockBackendInterceptor` en `WORKBENCH_HTTP_INTERCEPTORS`:
 * las respuestas mockeadas ya están en camelCase (fixtures) y no deben pasar
 * por esta conversión; solo el tráfico que realmente sale a la red del
 * backend real necesita el wire format snake_case.
 */
export const wireCaseInterceptor: HttpInterceptorFn = (req, next) => {
  if (req.context.get(WIRE_CASE_PASSTHROUGH)) {
    return next(req);
  }

  const outgoing = isPlainJsonBody(req.body)
    ? req.clone({ body: transformKeysDeep(req.body, camelToSnakeKey) })
    : req;

  return next(outgoing).pipe(
    map((event) => {
      if (event instanceof HttpResponse && isPlainJsonBody(event.body)) {
        return event.clone({ body: transformKeysDeep(event.body, snakeToCamelKey) });
      }
      return event;
    })
  );
};
