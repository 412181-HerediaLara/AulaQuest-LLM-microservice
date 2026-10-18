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

  it('no muestra banner cuando un desafío todavía no tiene subcalibración (409 esperado del backend)', () => {
    const url = `${COURSE}/challenge-calibrations/00000000-0000-4000-8000-000000000301/reviews`;

    expect(fail(url, 409, { code: 'CALIBRATION_CHALLENGE_NOT_ELIGIBLE' }).activeProblem()).toBeNull();
  });

  it('tampoco lo muestra con un 404 al leer la subcalibración (así responden los mocks)', () => {
    expect(fail(`${COURSE}/challenge-calibrations/ch-1/reviews`, 404).activeProblem()).toBeNull();
  });

  it('sí muestra un 409 con otro código al leer la subcalibración, que es un conflicto real', () => {
    const url = `${COURSE}/challenge-calibrations/ch-1/reviews`;

    expect(fail(url, 409, { code: 'CALIBRATION_REBASE_CONFLICT' }).activeProblem()?.status).toBe(409);
  });

  it('no muestra banner cuando el curso no tiene calibración activa (404 esperado)', () => {
    expect(fail(`${COURSE}/active-calibration`, 404).activeProblem()).toBeNull();
  });

  it('sí muestra el 404 al guardar un borrador, que no es esperado', () => {
    expect(fail(`${COURSE}/challenge-calibrations/ch-1/draft`, 404).activeProblem()?.status).toBe(404);
  });

  it('sí muestra un error 500 al leer la subcalibración', () => {
    expect(fail(`${COURSE}/challenge-calibrations/ch-1/reviews`, 500).activeProblem()?.status).toBe(500);
  });
});
