import {
  AttemptClosedMessage,
  BridgeEvent,
  EventEnvelope,
  ParsedEvent,
  TranscriptMessage,
} from '../models/evaluador.models';

/** Alumno de la demo. */
export const LEARNER = 'b1e2c3d4-0004-4a00-8000-000000000004';
/** Curso/cohorte de la demo. */
export const COHORT = 'b1e2c3d4-0003-4a00-8000-000000000003';
/** Curso con docente en labs/infra/courses/expectations.json. */
export const COURSE = '22222222-2222-2222-2222-222222222222';
/** Productor de ATTEMPT_CLOSED (Tema 05). */
export const PRODUCER = 'tema-05-practice-service';
/** Productor de los SCORE_* (este servicio). */
export const SERVICE_PRODUCER = 'tema-07-llm-service';
/** Dimensiones institucionales, en el orden en que se muestran. */
export const DIMENSIONS = ['autonomy', 'clarity', 'progression', 'compliance', 'efficiency'] as const;
/** Nombre visible de cada dimensión. */
export const DIMENSION_LABELS: Record<string, string> = {
  autonomy: 'Autonomía',
  clarity: 'Claridad',
  progression: 'Progresión',
  compliance: 'Cumplimiento',
  efficiency: 'Eficiencia',
};

/** Transcripción por defecto: buen uso de la IA. */
export const DEFAULT_TRANSCRIPT: TranscriptMessage[] = [
  { role: 'student', content: 'No entiendo por qué mi recursión no corta' },
  { role: 'tutor', content: '¿Qué pasa con n en cada llamada?' },
  { role: 'student', content: 'Ah, nunca lo decremento. Lo arreglo yo.' },
];

/** Transcripciones de ejemplo del formulario «Probá vos». */
export const TRANSCRIPT_PRESETS: { label: string; transcript: TranscriptMessage[] }[] = [
  { label: 'Buen uso de la IA', transcript: DEFAULT_TRANSCRIPT },
  {
    label: 'Pidió la solución',
    transcript: [
      { role: 'student', content: 'Dame el código completo del ejercicio' },
      { role: 'tutor', content: 'Contame qué probaste hasta ahora' },
      { role: 'student', content: 'Nada, pegame la solución' },
    ],
  },
  { label: 'Sin transcripción', transcript: [] },
];

/** Bytes aleatorios en hexadecimal. */
export function randomHex(bytes: number): string {
  const buffer = new Uint8Array(bytes);
  crypto.getRandomValues(buffer);
  return Array.from(buffer, b => b.toString(16).padStart(2, '0')).join('');
}

/** Instante actual en ISO-8601 con segundos (formato que valida el listener). */
export function isoSeconds(): string {
  return new Date().toISOString().replace(/\.\d{3}Z$/, 'Z');
}

/** Cómo armar un cierre de intento; todo se puede pisar para provocar errores. */
export interface AttemptClosedOptions {
  attemptId?: string;
  cohort?: string;
  learner?: string;
  transcript?: unknown;
  payload?: Record<string, unknown>;
  eventId?: string;
  eventType?: string;
  noVersion?: boolean;
  noTraceparent?: boolean;
  noRequestId?: boolean;
}

/** Arma un ATTEMPT_CLOSED con el envelope y los headers obligatorios del contrato. */
export function buildAttemptClosed(options: AttemptClosedOptions = {}): AttemptClosedMessage {
  const attemptId = options.attemptId ?? crypto.randomUUID();
  const traceId = randomHex(16);
  const parentId = randomHex(8);
  const payload = options.payload ?? {
    attemptId,
    courseCohortId: options.cohort ?? COHORT,
    learnerId: options.learner ?? LEARNER,
    transcript: options.transcript ?? DEFAULT_TRANSCRIPT,
  };
  const envelope: EventEnvelope = {
    eventId: options.eventId ?? crypto.randomUUID(),
    eventType: options.eventType ?? 'ATTEMPT_CLOSED',
    eventVersion: 1,
    timestamp: isoSeconds(),
    producer: PRODUCER,
    payload,
  };
  if (options.noVersion) {
    delete envelope.eventVersion;
  }
  const headers: Record<string, string> = {};
  if (!options.noTraceparent) {
    headers['traceparent'] = `00-${traceId}-${parentId}-01`;
  }
  if (!options.noRequestId) {
    headers['X-Request-Id'] = 'req-' + attemptId;
  }
  return { attemptId, eventId: envelope.eventId, traceId, parentId, headers, envelope };
}

/** Interpreta un mensaje del puente: envelope (si es JSON) y tipo de evento. */
export function parseEvent(event: BridgeEvent): ParsedEvent {
  let envelope: EventEnvelope | null = null;
  try {
    envelope = JSON.parse(event.value) as EventEnvelope;
  } catch {
    envelope = null;
  }
  const type = event.headers?.['eventType'] ?? envelope?.eventType ?? '?';
  return { ...event, envelope, type };
}

/** Los SCORE_CALCULATED de una lista. */
export const scoresOf = (list: ParsedEvent[]): ParsedEvent[] =>
  list.filter(e => e.type === 'SCORE_CALCULATED');
/** Los SCORE_DEFERRED de una lista. */
export const deferredOf = (list: ParsedEvent[]): ParsedEvent[] =>
  list.filter(e => e.type === 'SCORE_DEFERRED');
/** Los SCORE_NOT_EVALUATED de una lista. */
export const notEvaluatedOf = (list: ParsedEvent[]): ParsedEvent[] =>
  list.filter(e => e.type === 'SCORE_NOT_EVALUATED');

/** Payload del envelope de un evento, o un objeto vacío. */
export function payloadOf(event: ParsedEvent | null | undefined): Record<string, unknown> {
  return (event?.envelope?.payload as Record<string, unknown> | undefined) ?? {};
}
