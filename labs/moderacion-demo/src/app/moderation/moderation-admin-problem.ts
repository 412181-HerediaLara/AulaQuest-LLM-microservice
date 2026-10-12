/** What the admin routes answer on an error: `application/problem+json` plus an `error` code and, sometimes, numbers. */
interface AdminProblemBody {
  detail?: string;
  error?: string;
  /** `missing_calls_changed`: the calls missing now. */
  missing_calls?: number;
  /** `responses_missing`: what is missing, by provider. */
  missing?: Record<string, number>;
}

/** The part of an `HttpErrorResponse` this file reads, so it can be tested without the Angular class. */
export interface AdminHttpError { status?: number; error?: AdminProblemBody | string | null; }

/**
 * Error codes of the contract 3.8.0 (`/admin/moderation/**`), in words an ADMIN can act on. A code that is not
 * here falls back to the service's own `detail`, so a new rule never shows up as a blank error.
 */
const MESSAGES: Record<string, string> = {
  provider_not_enabled: 'Ese proveedor no está habilitado.',
  nothing_to_complete: 'No falta ninguna respuesta: no hay nada que completar.',
  completion_in_progress: 'Ya hay una corrida completando respuestas de ese proveedor. Esperá a que termine.',
  exam_missing: 'Esta versión todavía no tiene examen guardado. Abrí la vista previa para examinarla; acá no hay excepción que valga.',
  exam_not_met: 'El examen no llega al 90 % o tiene falsos positivos. Podés activarla solo con un motivo de excepción.',
  active_version_changed: 'La política vigente cambió mientras mirabas. Volvé a cargar las versiones y probá de nuevo.',
  already_active: 'Esa versión ya es la que rige.',
  idempotency_key_reused: 'Esa clave ya se usó para otra versión. Probá de nuevo.',
  reason_required: 'Falta el motivo.',
  policy_not_unanimous: 'Una categoría del corpus tiene casos con distinta severidad: no se puede derivar la política.',
  policy_version_not_found: 'Esa versión de política no existe.',
  golden_version_not_found: 'La versión del golden set no existe.',
  category_map_unknown_category: 'El mapa nombra una categoría que el corpus no tiene.',
  none_must_be_low: 'Una categoría que no es una violación tiene que ser LOW.',
  provider_category_not_unanimous: 'Las categorías del corpus que van a una misma categoría del proveedor no coinciden en severidad.',
  provider_category_mismatch: 'El mapa del proveedor contradice al corpus en una categoría.',
};

/** `responses_missing` names the providers and how many answers each lacks. */
function missingText(missing: Record<string, number> | undefined): string {
  const parts = Object.entries(missing ?? {}).map(([provider, count]) => `${provider}: ${count}`);
  return parts.length ? ` Faltan respuestas de ${parts.join(', ')}.` : '';
}

/**
 * Turns a failed admin call into one message. Order: no answer at all, then 401/403, then the `error` code of the
 * contract, then the service's `detail`, then a generic line with the status. It never shows student text: the
 * admin routes do not return any.
 */
export function describeAdminProblem(err: AdminHttpError): string {
  const body = err.error && typeof err.error === 'object' ? err.error : {};
  const status = err.status ?? 0;
  if (!status) return 'No se pudo contactar al moderador. ¿Está levantado el stack demo (scripts/up.sh moderacion en tpi-llm)?';
  if (status === 401 || status === 403) {
    return 'El moderador no te dio permiso para esta acción. La consola necesita la identidad de ADMIN del Back Office (el gateway de laboratorio la agrega).';
  }
  if (body.error === 'missing_calls_changed') {
    return `Cambió la cantidad de llamadas que faltan${body.missing_calls !== undefined ? ` (ahora ${body.missing_calls})` : ''}. Volvé a mirarla antes de confirmar.`;
  }
  if (body.error === 'responses_missing') {
    return `Faltan respuestas guardadas: no se calibra con datos parciales.${missingText(body.missing)} Completalas primero.`;
  }
  if (body.error && MESSAGES[body.error]) return MESSAGES[body.error];
  if (body.detail) return body.detail;
  return `El moderador respondió ${status}.`;
}
