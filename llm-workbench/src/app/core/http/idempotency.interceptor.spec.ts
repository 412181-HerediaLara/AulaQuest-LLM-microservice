import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { idempotencyInterceptor } from './idempotency.interceptor';

describe('idempotencyInterceptor', () => {
  let http: HttpClient;
  let controller: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([idempotencyInterceptor])), provideHttpClientTesting()]
    });
    http = TestBed.inject(HttpClient);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => controller.verify());

  it('issues a fresh key for each new mutation at the same route', () => {
    http.put('/api/llm/model-assignments/evaluator', { deploymentId: 'model-a' }).subscribe();
    http.put('/api/llm/model-assignments/evaluator', { deploymentId: 'model-b' }).subscribe();

    const [first, second] = controller.match('/api/llm/model-assignments/evaluator');
    const firstKey = first.request.headers.get('Idempotency-Key');
    const secondKey = second.request.headers.get('Idempotency-Key');
    first.flush({});
    second.flush({});

    expect(firstKey).toMatch(/^[0-9a-f-]{36}$/);
    expect(secondKey).toMatch(/^[0-9a-f-]{36}$/);
    expect(secondKey).not.toBe(firstKey);
  });

  it.each([
    ['POST', '/api/llm/courses/c1/rubrics'],
    ['PATCH', '/api/llm/courses/c1/rubrics/r1'],
    ['POST', '/api/llm/courses/c1/rubrics/r1/publish'],
    ['POST', '/api/llm/courses/c1/rubrics/r1/next-version'],
    ['POST', '/api/llm/courses/c1/golden-sets'],
    ['POST', '/api/llm/courses/c1/golden-sets/g1/cases'],
    ['POST', '/api/llm/courses/c1/golden-sets/g1/publish'],
    ['POST', '/api/llm/courses/c1/golden-sets/copy-from-base/base1']
  ])('adds a key to required %s %s requests', (method, url) => {
    http.request(method, url, { body: {} }).subscribe();
    const request = controller.expectOne(url);
    expect(request.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    request.flush({});
  });

});
