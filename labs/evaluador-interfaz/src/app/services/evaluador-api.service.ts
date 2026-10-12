import { HttpClient, HttpErrorResponse, HttpHeaders, HttpResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, of } from 'rxjs';
import {
  AttemptClosedMessage,
  BridgeEventsResponse,
  EvaluatorDeployment,
  HttpExchange,
  IdentityProfile,
  ModelAssignment,
  ProblemDetail,
  ProviderCredentialStatus,
} from '../models/evaluador.models';

/** Prefijo con que el Gateway simulado de la demo inyecta cada identidad. */
const PREFIX: Record<IdentityProfile, string> = {
  service: '',
  admin: '/demo/admin',
  kafka: '/demo/kafka',
};

/** Opciones de un pedido. */
interface CallOptions {
  body?: unknown;
  idempotencyKey?: string;
}

/**
 * Cliente HTTP tipado de la demo del evaluador. Todo pasa por el API Gateway de la demo
 * (`/api/llm/**` y `/demo/**`); `tracingInterceptor` agrega `traceparent` y `X-Request-Id`.
 * Nunca falla: cada pedido devuelve un {@link HttpExchange} con el estado y, si hubo error,
 * el ProblemDetail (RFC 7807). Así la pantalla decide qué mostrar y nada se reintenta solo.
 */
@Injectable({ providedIn: 'root' })
export class EvaluadorApiService {
  private readonly http = inject(HttpClient);

  /** Salud de llm-service (`GET /api/llm/public/ping`). */
  ping(): Observable<HttpExchange> {
    return this.call('GET', '/api/llm/public/ping', 'service');
  }

  /** Salud del puente Kafka de la demo. */
  bridgeHealth(): Observable<HttpExchange> {
    return this.call('GET', '/health', 'kafka');
  }

  /**
   * Publica un `ATTEMPT_CLOSED` en `llm.events` a través del puente.
   * @param message cierre de intento con envelope y headers
   * @param key clave Kafka opcional: misma clave, misma partición y mismo orden
   */
  publish(message: AttemptClosedMessage, key?: string): Observable<HttpExchange> {
    const body: Record<string, unknown> = {
      headers: message.headers,
      value: JSON.stringify(message.envelope),
    };
    if (key) {
      body['key'] = key;
    }
    return this.call('POST', '/publish', 'kafka', { body });
  }

  /** Mensajes de `llm.events` que mencionan el texto buscado (un attemptId o una cohorte). */
  events(query: string): Observable<HttpExchange & { body: BridgeEventsResponse | null }> {
    return this.call('GET', '/events?q=' + encodeURIComponent(query), 'kafka') as Observable<
      HttpExchange & { body: BridgeEventsResponse | null }
    >;
  }

  /** Deployment asignado hoy a la función EVALUATOR. */
  evaluatorAssignment(): Observable<HttpExchange & { body: ModelAssignment | null }> {
    return this.call('GET', '/api/llm/model-assignments/evaluator', 'admin') as Observable<
      HttpExchange & { body: ModelAssignment | null }
    >;
  }

  /** Asigna un deployment a la función EVALUATOR (PUT idempotente). */
  assignEvaluator(deploymentId: string): Observable<HttpExchange> {
    return this.call('PUT', '/api/llm/model-assignments/evaluator', 'admin', {
      body: { model_deployment_id: deploymentId },
      idempotencyKey: crypto.randomUUID(),
    });
  }

  /**
   * Credenciales de proveedor reducidas a id, proveedor y estado. El cuerpo original no se
   * conserva: aunque el servicio ya no devuelve el secreto, la demo nunca lo podría mostrar.
   */
  providerCredentials(): Observable<HttpExchange & { body: { items: ProviderCredentialStatus[] } | null }> {
    return this.call('GET', '/api/llm/admin/provider-credentials', 'admin').pipe(
      map(exchange => ({ ...exchange, body: redactCredentials(exchange.body) })),
    );
  }

  /** Deployments candidatos del evaluador. */
  evaluatorModels(): Observable<HttpExchange & { body: { items: EvaluatorDeployment[] } | null }> {
    return this.call('GET', '/api/llm/admin/evaluator-models', 'admin') as Observable<
      HttpExchange & { body: { items: EvaluatorDeployment[] } | null }
    >;
  }

  /** Crea un deployment candidato sobre una credencial. */
  createDeployment(credentialId: string, modelId: string, slot: number): Observable<HttpExchange> {
    return this.call(
      'POST',
      `/api/llm/admin/provider-credentials/${encodeURIComponent(credentialId)}/deployments`,
      'admin',
      { body: { model_id: modelId, slot } },
    );
  }

  /** Archiva un deployment candidato del evaluador. */
  archiveEvaluatorModel(deploymentId: string): Observable<HttpExchange> {
    return this.call(
      'DELETE',
      `/api/llm/admin/evaluator-models/${encodeURIComponent(deploymentId)}`,
      'admin',
    );
  }

  /** Lectura de solo consulta con identidad de admin (sección «Lo que rodea al evaluador»). */
  read(path: string): Observable<HttpExchange> {
    return this.call('GET', path, 'admin');
  }

  private call(
    method: string,
    path: string,
    profile: IdentityProfile,
    options: CallOptions = {},
  ): Observable<HttpExchange> {
    const url = PREFIX[profile] + path;
    let headers = new HttpHeaders();
    if (options.idempotencyKey) {
      headers = headers.set('Idempotency-Key', options.idempotencyKey);
    }
    const started = performance.now();
    const elapsed = (): number => Math.round(performance.now() - started);
    const base = { method, url, profile, requestBody: options.body };
    return this.http
      .request(method, url, { body: options.body, headers, observe: 'response', responseType: 'text' })
      .pipe(
        map((response: HttpResponse<string>) => ({
          ...base,
          status: response.status,
          ms: elapsed(),
          body: parseBody(response.body),
          problem: null,
        })),
        catchError((error: HttpErrorResponse) => {
          const body = parseBody(typeof error.error === 'string' ? error.error : null);
          return of({ ...base, status: error.status, ms: elapsed(), body, problem: toProblem(error.status, body) });
        }),
      );
  }
}

/** Interpreta el cuerpo como JSON; si no lo es, lo deja como texto. */
export function parseBody(text: string | null): unknown {
  if (!text) {
    return null;
  }
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

/** Arma un ProblemDetail a partir de una respuesta de error, sin inventar datos. */
export function toProblem(status: number, body: unknown): ProblemDetail {
  if (status === 0) {
    return { status: 0, title: 'Sin conexión', detail: 'No se pudo contactar al Gateway de la demo.' };
  }
  if (body && typeof body === 'object') {
    const problem = body as ProblemDetail;
    return { ...problem, status: problem.status ?? status };
  }
  return { status, title: 'Error en la operación', detail: typeof body === 'string' ? body : undefined };
}

/** Deja de una lista de credenciales solo id, proveedor y estado. */
export function redactCredentials(body: unknown): { items: ProviderCredentialStatus[] } | null {
  if (!body || typeof body !== 'object' || !Array.isArray((body as { items?: unknown }).items)) {
    return null;
  }
  const items = (body as { items: Record<string, unknown>[] }).items.map(item => ({
    id: String(item['id'] ?? ''),
    provider_key: String(item['provider_key'] ?? ''),
    state: String(item['state'] ?? ''),
  }));
  return { items };
}
