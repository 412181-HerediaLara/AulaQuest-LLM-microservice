import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';

import { WorkbenchContextStore } from '../context/workbench-context.store';
import { problemDetailInterceptor } from './problem-detail.interceptor';

function setup() {
  TestBed.configureTestingModule({
    providers: [provideHttpClient(withInterceptors([problemDetailInterceptor])), provideHttpClientTesting()]
  });
  return {
    http: TestBed.inject(HttpClient),
    controller: TestBed.inject(HttpTestingController),
    store: TestBed.inject(WorkbenchContextStore)
  };
}

function fail(url: string, status: number, body: object | null = null) {
  const { http, controller, store } = setup();
  http.get(url).subscribe({ error: () => undefined });
  controller.expectOne(url).flush(body, { status, statusText: 'x' });
  return store;
}

const COURSE = '/api/llm/courses/22222222-2222-2222-2222-222222222222';

describe('problemDetailInterceptor · banner global', () => {
  it('publica los errores inesperados', () => {
    expect(fail(`${COURSE}/calibrations`, 500).activeProblem()?.status).toBe(500);
  });

  it('no muestra banner cuando el curso no tiene calibración activa (404 esperado)', () => {
    expect(fail(`${COURSE}/active-calibration`, 404).activeProblem()).toBeNull();
  });
});
