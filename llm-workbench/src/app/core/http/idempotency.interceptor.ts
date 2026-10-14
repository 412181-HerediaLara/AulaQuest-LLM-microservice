import { HttpContextToken, type HttpInterceptorFn } from '@angular/common/http';

import { generateUuidV4 } from '../util/uuid';

export const IDEMPOTENCY_KEY_HEADER = 'Idempotency-Key';

/**
 * Marca explícitamente una request como idempotente aunque su URL no figure en
 * la whitelist (útil para mutaciones nuevas que el backend haga idempotentes).
 */
export const IDEMPOTENT_REQUEST = new HttpContextToken<boolean>(() => false);

/**
 * Identificador lógico del envío (formulario). Mientras se reenvíe el mismo
 * `SUBMISSION_ID`, el interceptor reutiliza la misma `Idempotency-Key`; al
 * limpiarlo/regenerarlo se fuerza una clave nueva.
 */
export const SUBMISSION_ID = new HttpContextToken<string>(() => '');
const GENERATED_KEY = new HttpContextToken<string>(() => '');

interface MutationRoute {
  readonly method: string;
  readonly pattern: RegExp;
}

/** Whitelist de mutaciones idempotentes del contrato `llm-service`. */
const MUTATION_ROUTES: readonly MutationRoute[] = [
  { method: 'POST', pattern: /\/rubrics(?:\/|$)/ },
  { method: 'PATCH', pattern: /\/rubrics(?:\/|$)/ },
  { method: 'POST', pattern: /\/golden-sets(?:\/|$)/ },
  { method: 'PATCH', pattern: /\/golden-sets(?:\/|$)/ },
  { method: 'POST', pattern: /\/golden-set-imports(?:\/|$)/ },
  { method: 'POST', pattern: /\/shadow-runs(?:\/|$)/ },
  { method: 'POST', pattern: /\/calibrations$/ },
  { method: 'PUT', pattern: /\/model-assignments\// }
];

function pathOf(url: string): string {
  return url.split('?')[0]?.split('#')[0] ?? url;
}

/**
 * `true` cuando la combinación método + URL corresponde a una mutación de la
 * whitelist. Las acciones derivadas (`/activate`, `/activate-preview`) no
 * matchean porque la regex de `calibrations` está anclada al final.
 */
export function isIdempotentMutation(method: string, url: string): boolean {
  const normalizedMethod = method.toUpperCase();
  const path = pathOf(url);
  return MUTATION_ROUTES.some(
    (route) => route.method === normalizedMethod && route.pattern.test(path)
  );
}

/** Genera una `Idempotency-Key` nueva (UUID v4). */
export function createIdempotencyKey(): string {
  return generateUuidV4();
}

/**
 * Adjunta `Idempotency-Key` a las mutaciones idempotentes.
 *
 * - Si la request ya trae el header (p.ej. `CalibrationApiService.startCalibration`
 *   lo setea explícitamente) no se toca.
 * - Cada nueva llamada HTTP recibe una clave propia; una repetición del mismo
 *   Observable conserva el valor en HttpContext durante sus reintentos.
 * - Si no hay clave previa, se genera una UUID v4.
 */
export const idempotencyInterceptor: HttpInterceptorFn = (req, next) => {
  const forced = req.context.get(IDEMPOTENT_REQUEST);
  if (!forced && !isIdempotentMutation(req.method, req.url)) {
    return next(req);
  }
  if (req.headers.has(IDEMPOTENCY_KEY_HEADER)) {
    return next(req);
  }

  const idempotencyKey = req.context.get(GENERATED_KEY) || createIdempotencyKey();
  req.context.set(GENERATED_KEY, idempotencyKey);

  return next(
    req.clone({ setHeaders: { [IDEMPOTENCY_KEY_HEADER]: idempotencyKey } })
  );
};
