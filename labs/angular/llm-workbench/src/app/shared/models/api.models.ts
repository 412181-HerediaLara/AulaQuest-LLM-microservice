/**
 * Tipos base compartidos por todos los tabs del Workbench.
 *
 * Este archivo congela los contratos transversales (trazabilidad, paginación y
 * máquina de estados de corridas) que consumen los agentes A02..A10. Los modelos
 * de dominio específicos de cada feature viven en `features/<feature>/models`.
 */

export type Uuid = string;
export type IsoDateTime = string;

export type JsonPrimitive = string | number | boolean | null;
export type JsonValue =
  | JsonPrimitive
  | readonly JsonValue[]
  | { readonly [key: string]: JsonValue };

/**
 * Estados de una corrida de calibración (global o jerárquica).
 *
 * `CANCELLED` queda declarado en el contrato aunque la operación de cancelación
 * esté diferida (D-155): el modelo debe poder representar el estado si el backend
 * llegara a emitirlo.
 */
export type CalibrationRunState = 'QUEUED' | 'RUNNING' | 'PASSED' | 'FAILED' | 'CANCELLED';

export const CALIBRATION_RUN_STATES = [
  'QUEUED',
  'RUNNING',
  'PASSED',
  'FAILED',
  'CANCELLED'
] as const satisfies readonly CalibrationRunState[];

export const TERMINAL_CALIBRATION_RUN_STATES = [
  'PASSED',
  'FAILED',
  'CANCELLED'
] as const satisfies readonly CalibrationRunState[];

export function isCalibrationRunState(value: unknown): value is CalibrationRunState {
  return (
    typeof value === 'string' &&
    (CALIBRATION_RUN_STATES as readonly string[]).includes(value)
  );
}

export function isTerminalCalibrationRunState(state: CalibrationRunState): boolean {
  return (TERMINAL_CALIBRATION_RUN_STATES as readonly CalibrationRunState[]).includes(state);
}

export interface PageRequest {
  readonly page: number;
  readonly size: number;
}

export interface Page<T> {
  readonly items: readonly T[];
  readonly page: number;
  readonly size: number;
  readonly total: number;
}

/**
 * Contexto W3C Trace Context propagado en cada request y mostrado en el banner
 * de diagnóstico del Workbench.
 */
export interface TraceContext {
  readonly traceparent: string;
  readonly traceId: string;
  readonly spanId: string;
  readonly sampled: boolean;
}

/**
 * Cabeceras transversales que viajan en cada request del Workbench.
 *
 * `X-Request-Id` y `traceparent` son obligatorios; el resto se agrega según la
 * operación (idempotencia, control de concurrencia optimista, identidad).
 */
export interface RequestHeaders {
  readonly 'X-Request-Id': string;
  readonly traceparent: string;
  readonly 'Idempotency-Key'?: string;
  readonly 'If-Match'?: string;
  readonly Authorization?: string;
  readonly 'Content-Type'?: string;
}
