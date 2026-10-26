/**
 * Modelos de la demo del evaluador (US #7084). Reflejan el contrato de llm-service
 * (docs/contracts/llm-service.openapi.yaml y llm-service.asyncapi.yaml) y el puente Kafka
 * de la demo (labs/html/evaluador-demo/bridge). Ningún modelo guarda claves ni prompts.
 */

/** Error RFC 7807 tal como lo devuelve llm-service o el Gateway. */
export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  code?: string;
  violations?: string[];
  retry_after?: number;
}

/** Perfil de identidad que inyecta el Gateway simulado de la demo según el prefijo. */
export type IdentityProfile = 'service' | 'admin' | 'kafka';

/** Un pedido HTTP hecho por la demo y lo que respondió, para mostrarlo al usuario. */
export interface HttpExchange {
  method: string;
  url: string;
  profile: IdentityProfile;
  requestBody?: unknown;
  /** Código HTTP; 0 si no hubo respuesta (red caída o CORS). */
  status: number;
  ms: number;
  body: unknown;
  problem: ProblemDetail | null;
}

/** Mensaje del tópico llm.events tal como lo devuelve el puente Kafka. */
export interface BridgeEvent {
  key: string | null;
  offset: number;
  timestamp: number;
  headers: Record<string, string>;
  value: string;
}

/** Respuesta de GET /demo/kafka/events. */
export interface BridgeEventsResponse {
  events: BridgeEvent[];
  truncated: boolean;
}

/** Envelope de un evento de plataforma (AsyncAPI). */
export interface EventEnvelope<P = Record<string, unknown>> {
  eventId: string;
  eventType: string;
  eventVersion?: number;
  timestamp: string;
  producer: string;
  payload: P;
}

/** Mensaje de llm.events ya interpretado. */
export interface ParsedEvent extends BridgeEvent {
  /** Envelope leído del valor; null si el valor no es JSON. */
  envelope: EventEnvelope | null;
  /** Tipo del evento (header eventType o envelope); "?" si no se sabe. */
  type: string;
}

/** Payload de SCORE_CALCULATED. */
export interface ScoreCalculatedPayload {
  attemptId: string;
  courseCohortId: string;
  learnerId: string;
  rubricVersionId?: string;
  score: number;
  dimensions: Record<string, number>;
  evaluator?: { provider: string; model: string };
}

/** Payload de SCORE_DEFERRED y SCORE_NOT_EVALUATED (los campos que muestra la demo). */
export interface ScoreWithoutGradePayload {
  attemptId: string;
  reason?: string;
  retryFrom?: string;
}

/** Mensaje de la transcripción de un intento. */
export interface TranscriptMessage {
  role: string;
  content: string;
  [extra: string]: unknown;
}

/** Datos del formulario «Probá vos». */
export interface AttemptCloseDraft {
  attemptId: string;
  courseCohortId: string;
  learnerId: string;
  transcript: unknown;
}

/** Cierre de intento listo para publicar en el puente. */
export interface AttemptClosedMessage {
  attemptId: string;
  eventId: string;
  traceId: string;
  parentId: string;
  headers: Record<string, string>;
  envelope: EventEnvelope;
}

/** GET/PUT /api/llm/model-assignments/evaluator. */
export interface ModelAssignment {
  model_deployment_id: string | null;
}

/** Credencial de proveedor reducida a lo que la demo necesita: nunca el secreto. */
export interface ProviderCredentialStatus {
  id: string;
  provider_key: string;
  state: string;
}

/** Deployment candidato del evaluador (GET /admin/evaluator-models). */
export interface EvaluatorDeployment {
  id: string;
  model_id: string;
  candidate_slot: number | null;
}

/** Estado de una tarea o escenario en pantalla. */
export type WorkState = 'idle' | 'running' | 'ok' | 'fail';

/** Una comprobación de un escenario. */
export interface ScenarioCheck {
  label: string;
  ok: boolean;
}

/** Resultado de ejecutar un escenario. */
export interface ScenarioResult {
  checks: ScenarioCheck[];
  calls: HttpExchange[];
  /** Pedido principal del escenario (para el resumen HTTP y latencia). */
  main?: HttpExchange;
  note?: string;
  /** Mensaje de llm.events que decidió el resultado, si hubo. */
  detail?: ParsedEvent | null;
}

/** Definición de un escenario de la demo. */
export interface ScenarioDefinition {
  id: string;
  group: string;
  title: string;
  description: string;
  expected: string;
  /** Paso del pipeline que decide el resultado. */
  step: string;
  /** Si cambia datos de la base local (y los restaura). */
  mutates?: boolean;
}

/** Paso del pipeline del evaluador. */
export interface PipelineStep {
  id: string;
  title: string;
  tags: { tone: 'neutral' | 'gold' | 'red'; text: string }[];
  description: string;
  reference: string;
}

/** Fila de la tabla «Estado y pendientes». */
export interface StatusRow {
  state: 'anda' | 'parcial' | 'falta' | 'doc';
  feature: string;
  detail: string;
  where: string;
}

/** Lectura de «Lo que rodea al evaluador». */
export interface RelatedRead {
  id: string;
  title: string;
  path: string;
  why: string;
}

/** Estado de salud de una dependencia. */
export interface HealthCheck {
  label: string;
  state: 'checking' | 'up' | 'down';
  detail?: string;
}
