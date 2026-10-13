import { Observable, of } from 'rxjs';
import { vi } from 'vitest';
import { BridgeEvent, HttpExchange, IdentityProfile } from '../models/evaluador.models';

/** Respuesta HTTP simulada. */
export function exchangeOf(status: number, body: unknown = null, profile: IdentityProfile = 'admin'): HttpExchange {
  return {
    method: 'GET',
    url: '/x',
    profile,
    status,
    ms: 3,
    body,
    problem: status >= 400 || status === 0 ? { status, title: 'Error', detail: 'detalle ' + status } : null,
  };
}

/** Mensaje de llm.events simulado con un envelope. */
export function bridgeEvent(type: string, attemptId: string, payload: Record<string, unknown>, headers: Record<string, string> = {}): BridgeEvent {
  const envelope = { eventId: crypto.randomUUID(), eventType: type, eventVersion: 1, timestamp: '2026-10-11T10:00:00Z', producer: 'tema-07-llm-service', payload: { attemptId, ...payload } };
  return { key: attemptId, offset: Math.floor(Math.random() * 1000), timestamp: Date.now(), headers: { eventType: type, ...headers }, value: JSON.stringify(envelope) };
}

/** EvaluadorApiService simulado: todo responde 200 vacío salvo lo que la prueba cambie. */
export function fakeApi() {
  type Call = (...args: any[]) => Observable<HttpExchange>;
  const fn = (impl: Call) => vi.fn<Call>(impl);
  const ok: Call = () => of(exchangeOf(200, {}));
  return {
    ping: fn(ok),
    bridgeHealth: fn(ok),
    publish: fn(() => of(exchangeOf(200, { offset: 1 }, 'kafka'))),
    events: fn(() => of(exchangeOf(200, { events: [], truncated: false }, 'kafka'))),
    evaluatorAssignment: fn(() => of(exchangeOf(200, { model_deployment_id: 'orig' }))),
    assignEvaluator: fn(ok),
    providerCredentials: fn(() => of(exchangeOf(200, { items: [] }))),
    evaluatorModels: fn(() => of(exchangeOf(200, { items: [] }))),
    createDeployment: fn(ok),
    archiveEvaluatorModel: fn(ok),
    read: fn(ok),
  };
}
