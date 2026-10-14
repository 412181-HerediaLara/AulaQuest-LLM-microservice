import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { sessionCookieInterceptor } from '../http/session-cookie.interceptor';
import { wireCaseInterceptor } from '../http/wire-case.interceptor';
import { CourseCohortsService } from './course-cohorts.service';

/** Cuerpo real de `GET /api/course/course-cohorts/me` para el gestor académico (platform-fixtures V2). */
const REAL_COHORTS_BODY = [
  {
    id: '00000000-0000-4000-8000-000000000201',
    course_code: 'PRG1',
    course_name: 'Programación I',
    cohort_name: '2026-1',
    cohort_status: 'ACTIVE',
    role: 'GESTOR'
  },
  {
    id: '00000000-0000-4000-8000-000000000203',
    course_code: 'BDD',
    course_name: 'Bases de datos',
    cohort_name: '2025-2',
    cohort_status: 'CLOSED',
    role: 'GESTOR'
  }
];

describe('CourseCohortsService', () => {
  let service: CourseCohortsService;
  let controller: HttpTestingController;

  beforeEach(() => {
    globalThis.sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([sessionCookieInterceptor, wireCaseInterceptor])),
        provideHttpClientTesting()
      ]
    });
    service = TestBed.inject(CourseCohortsService);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
  });

  it('carga desde GET /api/course/course-cohorts/me con cookie de sesión y mapea el JSON real a opciones', () => {
    service.load();

    expect(service.status()).toBe('loading');
    const req = controller.expectOne('/api/course/course-cohorts/me');
    expect(req.request.method).toBe('GET');
    expect(req.request.withCredentials).toBe(true);
    expect(req.request.headers.keys()).toEqual([]);

    req.flush(REAL_COHORTS_BODY);

    expect(service.status()).toBe('ready');
    expect(service.cohorts()).toEqual([
      { courseCohorteId: '00000000-0000-4000-8000-000000000201', label: 'Programación I · 2026-1' },
      { courseCohorteId: '00000000-0000-4000-8000-000000000203', label: 'Bases de datos · 2025-2' }
    ]);
    expect(service.errorStatus()).toBeNull();
  });

  it('usa el id como etiqueta cuando curso y cohorte vienen vacíos', () => {
    service.load();
    controller.expectOne('/api/course/course-cohorts/me').flush([
      { id: 'cohorte-2', course_code: '', course_name: '   ', cohort_name: '', cohort_status: 'ACTIVE', role: 'PROFESSOR' }
    ]);

    expect(service.cohorts()).toEqual([{ courseCohorteId: 'cohorte-2', label: 'cohorte-2' }]);
  });

  it('no dispara una segunda carga mientras hay una pendiente', () => {
    service.load();
    service.load();

    controller.expectOne('/api/course/course-cohorts/me').flush([]);
    controller.expectNone('/api/course/course-cohorts/me');
    expect(service.status()).toBe('ready');
  });

  it('401 vacía la lista, expone el código y no queda en loading', () => {
    service.load();
    controller
      .expectOne('/api/course/course-cohorts/me')
      .flush({ title: 'Unauthorized' }, { status: 401, statusText: 'Unauthorized' });

    expect(service.status()).toBe('error');
    expect(service.errorStatus()).toBe(401);
    expect(service.cohorts()).toEqual([]);
  });

  it('403 expone el código sin inventar cursos', () => {
    service.load();
    controller.expectOne('/api/course/course-cohorts/me').flush(null, { status: 403, statusText: 'Forbidden' });

    expect(service.status()).toBe('error');
    expect(service.errorStatus()).toBe(403);
    expect(service.cohorts()).toEqual([]);
  });

  it('mapea etiqueta con una sola parte y cae al id si faltan curso y cohorte', () => {
    service.load();
    controller.expectOne('/api/course/course-cohorts/me').flush([
      { id: 'solo-curso', course_name: 'Programación I' },
      { id: 'sin-partes' }
    ]);

    expect(service.cohorts()).toEqual([
      { courseCohorteId: 'solo-curso', label: 'Programación I' },
      { courseCohorteId: 'sin-partes', label: 'sin-partes' }
    ]);
  });

  it('un error de red deja la lista vacía y reporta status 0', () => {
    service.load();
    controller.expectOne('/api/course/course-cohorts/me').error(new ProgressEvent('network'));
    expect(service.status()).toBe('error');
    expect(service.errorStatus()).toBe(0);
    expect(service.cohorts()).toEqual([]);
  });

  it('reload descarta la carga en vuelo y vuelve a pedir las cohortes', () => {
    service.load();
    controller.expectOne('/api/course/course-cohorts/me');
    service.reload();

    controller.expectOne('/api/course/course-cohorts/me').flush([REAL_COHORTS_BODY[1]]);
    expect(service.cohorts()).toEqual([
      { courseCohorteId: '00000000-0000-4000-8000-000000000203', label: 'Bases de datos · 2025-2' }
    ]);
    expect(service.status()).toBe('ready');
  });

  it('503 queda en error y permite reintentar con una nueva petición', () => {
    service.load();
    controller
      .expectOne('/api/course/course-cohorts/me')
      .flush(null, { status: 503, statusText: 'Service Unavailable' });

    expect(service.errorStatus()).toBe(503);

    service.load();
    expect(service.status()).toBe('loading');
    controller.expectOne('/api/course/course-cohorts/me').flush([REAL_COHORTS_BODY[0]]);
    expect(service.status()).toBe('ready');
    expect(service.errorStatus()).toBeNull();
  });
});
