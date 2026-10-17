import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { HttpExchange } from '../models/evaluador.models';
import { buildAttemptClosed } from '../scenarios/attempt-closed';
import { EvaluadorApiService, redactCredentials, toProblem } from './evaluador-api.service';

describe('EvaluadorApiService', () => {
  let api: EvaluadorApiService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    api = TestBed.inject(EvaluadorApiService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  const answer = async (
    call: Promise<HttpExchange>,
    url: string,
    body: unknown,
    init: { status: number; statusText: string } = { status: 200, statusText: 'OK' },
  ): Promise<HttpExchange> => {
    http.expectOne(url).flush(typeof body === 'string' ? body : JSON.stringify(body), init);
    return call;
  };

  it('2xx: devuelve el estado y el cuerpo, sin problema', async () => {
    const exchange = await answer(firstValueFrom(api.evaluatorAssignment()), '/demo/admin/api/llm/model-assignments/evaluator', {
      model_deployment_id: 'd1',
    });

    expect(exchange.status).toBe(200);
    expect(exchange.profile).toBe('admin');
    expect(exchange.body).toEqual({ model_deployment_id: 'd1' });
    expect(exchange.problem).toBeNull();
  });

  it('400: transforma el error en ProblemDetail sin fallar el observable', async () => {
    const exchange = await answer(
      firstValueFrom(api.read('/api/llm/rubric-templates')),
      '/demo/admin/api/llm/rubric-templates',
      { title: 'Bad Request', detail: 'parámetro inválido', violations: ['from'] },
      { status: 400, statusText: 'Bad Request' },
    );

    expect(exchange.status).toBe(400);
    expect(exchange.problem).toEqual({ title: 'Bad Request', detail: 'parámetro inválido', violations: ['from'], status: 400 });
  });

  it('429: conserva retry_after', async () => {
    const exchange = await answer(
      firstValueFrom(api.ping()),
      '/api/llm/public/ping',
      { status: 429, title: 'Too Many Requests', retry_after: 20 },
      { status: 429, statusText: 'Too Many Requests' },
    );

    expect(exchange.problem?.retry_after).toBe(20);
  });

  it('5xx con cuerpo de texto: igual hay un ProblemDetail', async () => {
    const exchange = await answer(firstValueFrom(api.bridgeHealth()), '/demo/kafka/health', 'upstream caído', {
      status: 502,
      statusText: 'Bad Gateway',
    });

    expect(exchange.problem).toEqual({ status: 502, title: 'Error en la operación', detail: 'upstream caído' });
  });

  it('red caída (status 0): problema «Sin conexión»', async () => {
    const call = firstValueFrom(api.ping());
    http.expectOne('/api/llm/public/ping').error(new ProgressEvent('error'), { status: 0, statusText: '' });

    const exchange = await call;

    expect(exchange.status).toBe(0);
    expect(exchange.problem?.title).toBe('Sin conexión');
  });

  it('publica en el puente con los headers del mensaje y el envelope como texto', async () => {
    const message = buildAttemptClosed();
    const call = firstValueFrom(api.publish(message, 'k1'));
    const request = http.expectOne('/demo/kafka/publish');

    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ headers: message.headers, value: JSON.stringify(message.envelope), key: 'k1' });
    request.flush(JSON.stringify({ offset: 1 }));
    expect((await call).status).toBe(200);
  });

  it('la asignación del evaluador va con Idempotency-Key', async () => {
    const call = firstValueFrom(api.assignEvaluator('d2'));
    const request = http.expectOne('/demo/admin/api/llm/model-assignments/evaluator');

    expect(request.request.method).toBe('PUT');
    expect(request.request.headers.has('Idempotency-Key')).toBe(true);
    expect(request.request.body).toEqual({ model_deployment_id: 'd2' });
    request.flush('{}');
    await call;
  });

  it('CA4: de una credencial solo queda id, proveedor y estado, nunca el secreto', async () => {
    const exchange = await answer(firstValueFrom(api.providerCredentials()), '/demo/admin/api/llm/admin/provider-credentials', {
      items: [{ id: 'c1', provider_key: 'fake', state: 'ACTIVE', api_key: 'sk-secreto', secret_hint: 'sk-…to' }],
    });

    expect(exchange.body).toEqual({ items: [{ id: 'c1', provider_key: 'fake', state: 'ACTIVE' }] });
    expect(JSON.stringify(exchange)).not.toContain('sk-');
  });

  it('las rutas de deployments escapan los ids', async () => {
    const call = firstValueFrom(api.archiveEvaluatorModel('a/b'));
    http.expectOne('/demo/admin/api/llm/admin/evaluator-models/a%2Fb').flush('');

    expect((await call).body).toBeNull();
  });

  it('helpers: toProblem respeta el status del cuerpo y redactCredentials ignora lo que no es lista', () => {
    expect(toProblem(500, { status: 503, title: 'x' }).status).toBe(503);
    expect(redactCredentials({ nada: true })).toBeNull();
  });
});
