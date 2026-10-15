import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it } from 'vitest';

import { sessionCookieInterceptor } from './session-cookie.interceptor';

describe('sessionCookieInterceptor', () => {
  let http: HttpClient;
  let controller: HttpTestingController;

  function setup(mode: 'LIVE' | 'MOCK'): void {
    globalThis.sessionStorage.clear();
    globalThis.sessionStorage.setItem('wb.context.mode', mode);
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([sessionCookieInterceptor])),
        provideHttpClientTesting()
      ]
    });
    http = TestBed.inject(HttpClient);
    controller = TestBed.inject(HttpTestingController);
  }

  afterEach(() => {
    controller.verify();
    globalThis.sessionStorage.clear();
  });

  it('en LIVE habilita withCredentials sin agregar cabeceras de identidad', () => {
    setup('LIVE');
    http.get('/api/llm/v1/rubrics').subscribe();

    const req = controller.expectOne('/api/llm/v1/rubrics');
    expect(req.request.withCredentials).toBe(true);
    const names = req.request.headers.keys().map((name) => name.toLowerCase());
    expect(names).toEqual([]);
    req.flush([]);
  });

  it('en MOCK no modifica la request', () => {
    setup('MOCK');
    http.get('/api/llm/v1/rubrics').subscribe();

    const req = controller.expectOne('/api/llm/v1/rubrics');
    expect(req.request.withCredentials).toBe(false);
    req.flush([]);
  });
});
