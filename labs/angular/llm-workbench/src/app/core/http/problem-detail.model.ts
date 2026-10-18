/**
 * Modelo RFC 7807 (`ProblemDetail`) y traducción a mensajes humanos en español.
 *
 * El backend `llm-service` responde errores como `application/problem+json`. En
 * varios casos el `detail` llega genérico o enmascarado, por eso el Workbench
 * mapea el `code` estructurado a un mensaje accionable sin inventar copy cuando
 * no hay un código conocido.
 *
 * Este archivo es puro (no importa Angular) para poder testearlo y reutilizarlo
 * desde interceptores, stores y componentes.
 */

/** Códigos de negocio conocidos que el Workbench sabe traducir. */
export type KnownProblemCode =
  | 'CALIBRATION_PRECONDITION_REQUIRED'
  | 'CALIBRATION_ACTIVATION_CONFLICT'
  | 'CALIBRATION_ALREADY_ACTIVE'
  | 'CALIBRATION_NOT_PASSED'
  | 'CALIBRATION_NOT_FOUND'
  | 'GOLDEN_SET_PUBLISH_MIN_CASES'
  | 'GOLDEN_SET_IMPORT_DUPLICATE'
  | 'REVISION_CONFLICT'
  | 'SKILL_CONTENT_REJECTED'
  | 'SKILL_CONTENT_TOO_LARGE'
  | 'VALIDATION_ERROR'
  | 'NOT_FOUND'
  | 'GENERIC_ERROR';

/** Representación tipada de un problema RFC 7807 emitido por el backend. */
export interface ProblemDetail {
  readonly type?: string;
  readonly title?: string;
  readonly status: number;
  readonly detail?: string;
  readonly instance?: string;
  readonly code?: string;
  readonly error?: string;
  readonly providerCode?: string;
  readonly requestId?: string;
  readonly missing_references?: readonly string[];
}

/** Mensaje de reemplazo cuando el backend no aporta ni código ni detalle. */
export const DEFAULT_PROBLEM_MESSAGE =
  'Ocurrió un error inesperado. Reintentá la operación o revisá los logs de correlación.';

/**
 * Diccionario de mensajes accionables por `code`.
 *
 * Mitiga el masking del backend: cuando el `detail` es genérico, el Workbench
 * muestra el mensaje humano asociado al código de negocio.
 */
export const PROBLEM_MESSAGES: Readonly<Record<KnownProblemCode, string>> = Object.freeze({
  CALIBRATION_PRECONDITION_REQUIRED:
    'El curso no tiene una calibración activa. Activá una corrida PASSED antes de crear una subcalibración.',
  CALIBRATION_ACTIVATION_CONFLICT:
    'La confirmación de migración quedó obsoleta. Volvé a generar el preview antes de activar.',
  CALIBRATION_ALREADY_ACTIVE:
    'El curso ya tiene una calibración activa. Desactivá la vigente o trabajá sobre el overlay existente.',
  CALIBRATION_NOT_PASSED:
    'Solo se puede activar una calibración aprobada. Revisá las métricas de precisión.',
  CALIBRATION_NOT_FOUND: 'No se encontró la corrida de calibración solicitada.',
  GOLDEN_SET_PUBLISH_MIN_CASES:
    'El Golden Set no se puede publicar: debe tener entre 3 y 5 casos completos.',
  GOLDEN_SET_IMPORT_DUPLICATE:
    'Ya existe una importación con esta clave de idempotencia. Regenerá la clave para iniciar una nueva.',
  REVISION_CONFLICT:
    'Otra persona modificó este recurso mientras lo editabas. Recargá para obtener la última revisión.',
  SKILL_CONTENT_REJECTED:
    'El contenido de la skill fue rechazado por la sanitización del servidor (HTML, imágenes o enlaces no permitidos).',
  SKILL_CONTENT_TOO_LARGE:
    'El contenido de la skill supera el tamaño máximo permitido. Reducilo y volvé a intentar.',
  VALIDATION_ERROR: 'La solicitud tiene datos inválidos. Revisá los campos marcados.',
  NOT_FOUND: 'No se encontró el recurso solicitado.',
  GENERIC_ERROR: 'La operación falló. Revisá el detalle e intentá nuevamente.'
});

function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object';
}

function readString(source: Record<string, unknown>, key: string): string | undefined {
  const value = source[key];
  return typeof value === 'string' && value.length > 0 ? value : undefined;
}

function readMissingReferences(source: Record<string, unknown>): readonly string[] | undefined {
  const value = source['missing_references'] ?? source['missingReferences'];
  if (!Array.isArray(value)) {
    return undefined;
  }
  const references = value.filter((item): item is string => typeof item === 'string');
  return references.length > 0 ? references : undefined;
}

/** Predicado de tipo para un `ProblemDetail` estructuralmente válido. */
export function isProblemDetail(value: unknown): value is ProblemDetail {
  if (!isRecord(value)) {
    return false;
  }
  return typeof value['status'] === 'number';
}

/**
 * Construye un `ProblemDetail` normalizado a partir del estado HTTP, el cuerpo
 * crudo de la respuesta y metadatos de correlación.
 *
 * El `requestId` se completa con el header `X-Request-Id` cuando el cuerpo no lo
 * trae, garantizando el eco exigido por AC-C2.
 */
export function buildProblemDetail(input: {
  readonly status: number;
  readonly body?: unknown;
  readonly requestId?: string;
  readonly instance?: string;
}): ProblemDetail {
  const source = isRecord(input.body) ? input.body : {};
  const bodyStatus = source['status'];
  const status =
    typeof bodyStatus === 'number' && bodyStatus >= 400 ? bodyStatus : input.status;

  const detail = readString(source, 'detail');
  const title = readString(source, 'title');
  const type = readString(source, 'type');
  const code = readString(source, 'code');
  const error = readString(source, 'error');
  const providerCode = readString(source, 'provider_code') ?? readString(source, 'providerCode');
  const instance = readString(source, 'instance') ?? input.instance;
  const requestId = readString(source, 'requestId') ?? readString(source, 'request_id') ?? input.requestId;
  const missingReferences = readMissingReferences(source);

  return {
    status,
    ...(type === undefined ? {} : { type }),
    ...(title === undefined ? {} : { title }),
    ...(detail === undefined ? {} : { detail }),
    ...(instance === undefined ? {} : { instance }),
    ...(code === undefined ? {} : { code }),
    ...(error === undefined ? {} : { error }),
    ...(providerCode === undefined ? {} : { providerCode }),
    ...(requestId === undefined ? {} : { requestId }),
    ...(missingReferences === undefined ? {} : { missing_references: missingReferences })
  };
}

/**
 * Devuelve el mensaje humano a mostrar: traducción por `code` cuando existe,
 * si no el `detail`/`title` del backend, y como último recurso un texto neutro.
 * Anexa las referencias faltantes cuando el problema las declara.
 */
export function humanMessageFor(problem: ProblemDetail | null | undefined): string {
  if (problem === null || problem === undefined) {
    return '';
  }

  if (problem.status === 401) {
    return 'Tu sesión de laboratorio no está activa o venció. Elegí tu perfil nuevamente para continuar.';
  }

  const known = isKnownProblemCode(problem.code) ? PROBLEM_MESSAGES[problem.code] : undefined;
  const base = providerMessage(problem.providerCode)
    ?? known
    ?? problem.detail
    ?? problem.title
    ?? DEFAULT_PROBLEM_MESSAGE;

  const references = problem.missing_references;
  if (references !== undefined && references.length > 0) {
    return `${base} Referencias faltantes: ${references.join(', ')}.`;
  }
  return base;
}

/** Traduce categorías seguras del adaptador sin exponer la respuesta del proveedor. */
function providerMessage(code: string | undefined): string | undefined {
  switch (code) {
    case 'PROVIDER_HTTP_400':
    case 'PROVIDER_INVALID_REQUEST':
      return 'El proveedor rechazó la solicitud para este modelo. Elegí otro modelo compatible o revisá su disponibilidad en tu cuenta.';
    case 'PROVIDER_HTTP_401':
    case 'PROVIDER_HTTP_403':
    case 'PROVIDER_AUTHENTICATION_FAILED':
      return 'El proveedor rechazó la credencial. Revisá la API key y que tenga acceso a Gemini API.';
    case 'PROVIDER_HTTP_404':
    case 'PROVIDER_MODEL_NOT_FOUND':
      return 'El modelo ya no está disponible para esta API key. Volvé a descubrir modelos y elegí otro.';
    case 'PROVIDER_HTTP_429':
      return 'El proveedor alcanzó su cuota o límite de solicitudes. Esperá un momento o revisá la cuota de la API key.';
    case 'PROVIDER_HTTP_503':
      return 'El proveedor no está disponible temporalmente. Reintentá la operación en unos minutos.';
    default:
      return undefined;
  }
}

/** Indica si un código corresponde a un mensaje humano conocido. */
export function isKnownProblemCode(value: unknown): value is KnownProblemCode {
  return typeof value === 'string' && Object.prototype.hasOwnProperty.call(PROBLEM_MESSAGES, value);
}
