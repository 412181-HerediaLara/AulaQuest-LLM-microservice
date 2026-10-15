import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting, type TestRequest } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../context/workbench-context.store';
import type { ProblemDetail } from '../http/problem-detail.model';
import { wireCaseInterceptor } from '../http/wire-case.interceptor';
import { LabSessionService } from './lab-session.service';
import { installLocalStorage } from '../../../testing/local-storage';

describe('LabSessionService', () => {
  let service: LabSessionService;
  let controller: HttpTestingController;

  beforeEach(() => {
    installLocalStorage();
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([wireCaseInterceptor])),
        provideHttpClientTesting()
      ]
    });
    service = TestBed.inject(LabSessionService);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
    localStorage.clear();
  });

  it('login envía sólo personaId con withCredentials y activa la persona al responder 2xx', () => {
    service.login('profesor');

    const req = controller.expectOne('/lab/login');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ personaId: 'profesor' });
    expect(req.request.withCredentials).toBe(true);
    expect(req.request.headers.keys()).toEqual([]);
    expect(service.status()).toBe('loading');

    req.flush(null, { status: 204, statusText: 'No Content' });

    expect(service.status()).toBe('active');
    expect(service.personaId()).toBe('profesor');
    expect(service.persona()?.label).toBe('Profesor');
    expect(service.errorMessage()).toBeNull();
  });

  it('un login o logout exitoso sube el epoch y descarta el problema del actor anterior', () => {
    const context = TestBed.inject(WorkbenchContextStore);
    const before = service.epoch();
    context.setActiveProblem({ status: 403, title: 'Forbidden' } as ProblemDetail);

    service.login('profesor');
    controller.expectOne('/lab/login').flush(null, { status: 204, statusText: 'No Content' });
    expect(service.epoch()).toBe(before + 1);
    expect(context.activeProblem()).toBeNull();

    service.logout();
    controller.expectOne('/lab/logout').flush(null, { status: 204, statusText: 'No Content' });
    expect(service.epoch()).toBe(before + 2);
  });

  it('un login fallido no cambia el epoch', () => {
    const before = service.epoch();
    service.login('profesor');
    controller.expectOne('/lab/login').flush(null, { status: 503, statusText: 'Unavailable' });
    expect(service.epoch()).toBe(before);
  });

  it('ignora personas que no están en el catálogo sin llamar a la red', () => {
    service.login('admin-inventado');
    controller.expectNone('/lab/login');
    expect(service.status()).toBe('anonymous');
  });

  it('no dispara una segunda petición mientras hay una sesión cambiando', () => {
    service.login('admin-plataforma');
    service.login('gestor-academico');

    const req = controller.expectOne('/lab/login');
    expect(req.request.body).toEqual({ personaId: 'admin-plataforma' });
    req.flush(null);
    controller.expectNone('/lab/login');
  });

  it('logout llama a /lab/logout con withCredentials y limpia la persona', () => {
    service.login('gestor-academico');
    controller.expectOne('/lab/login').flush(null);

    service.logout();
    const req = controller.expectOne('/lab/logout');
    expect(req.request.method).toBe('POST');
    expect(req.request.withCredentials).toBe(true);
    req.flush(null);

    expect(service.status()).toBe('anonymous');
    expect(service.persona()).toBeNull();
  });

  it('401 al iniciar sesión deja la sesión anónima con mensaje controlado', () => {
    service.login('profesor');
    controller.expectOne('/lab/login').flush(
      { status: 401, title: 'Unauthorized' },
      { status: 401, statusText: 'Unauthorized' }
    );

    expect(service.status()).toBe('anonymous');
    expect(service.persona()).toBeNull();
    expect(service.errorMessage()).toContain('no es válida o expiró');
  });

  it('403 deja la sesión en error con mensaje de permisos y permite reintentar', () => {
    service.login('profesor-solo-lectura');
    controller.expectOne('/lab/login').flush(null, { status: 403, statusText: 'Forbidden' });

    expect(service.status()).toBe('error');
    expect(service.errorMessage()).toContain('no tiene permiso');

    service.login('profesor');
    expect(service.errorMessage()).toBeNull();
    controller.expectOne('/lab/login').flush(null);
    expect(service.status()).toBe('active');
  });

  it('503 deja la sesión en error sin congelar la UI (no queda en loading)', () => {
    service.login('admin-plataforma');
    controller.expectOne('/lab/login').flush(null, { status: 503, statusText: 'Service Unavailable' });

    expect(service.isLoading()).toBe(false);
    expect(service.status()).toBe('error');
    expect(service.errorMessage()).toContain('no está disponible');
  });

  it('un fallo de logout conserva la persona activa y reporta el error', () => {
    service.login('profesor');
    controller.expectOne('/lab/login').flush(null);

    service.logout();
    controller.expectOne('/lab/logout').flush(null, { status: 503, statusText: 'Service Unavailable' });

    expect(service.status()).toBe('error');
    expect(service.personaId()).toBe('profesor');
  });

  it('no expone la cookie ni cabeceras de identidad en la request', () => {
    service.login('admin-plataforma');
    const req: TestRequest = controller.expectOne('/lab/login');
    const headerNames = req.request.headers.keys().map((name) => name.toLowerCase());
    expect(headerNames).not.toContain('authorization');
    expect(headerNames.some((name) => name.startsWith('x-'))).toBe(false);
    req.flush(null);
  });

  it('ignora el logout mientras hay una operación en curso', () => {
    service.login('profesor');
    service.logout();
    controller.expectNone('/lab/logout');
    controller.expectOne('/lab/login').flush(null);
  });

  it('un 500 al iniciar sesión queda en error con el mensaje de respaldo', () => {
    service.login('profesor');
    controller.expectOne('/lab/login').flush(null, { status: 500, statusText: 'Server Error' });

    expect(service.status()).toBe('error');
    expect(service.errorMessage()).toBe('No se pudo iniciar la sesión de laboratorio');
  });

  it('un fallo de logout reporta el error de respaldo', () => {
    service.login('profesor');
    controller.expectOne('/lab/login').flush(null);
    service.logout();
    controller.expectOne('/lab/logout').flush(null, { status: 500, statusText: 'Server Error' });
    expect(service.errorMessage()).toBe('No se pudo cerrar la sesión de laboratorio');
  });
});

describe('LabSessionService · restauración de sesión', () => {
  afterEach(() => {
    localStorage.clear();
    vi.restoreAllMocks();
    TestBed.resetTestingModule();
  });

  function configure(): { service: LabSessionService; controller: HttpTestingController } {
    installLocalStorage();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([wireCaseInterceptor])),
        provideHttpClientTesting()
      ]
    });
    return { service: TestBed.inject(LabSessionService), controller: TestBed.inject(HttpTestingController) };
  }

  it('restaura la persona recordada al construir el servicio', () => {
    installLocalStorage();
    localStorage.setItem('wb.lab-session.persona', 'profesor');
    const { service, controller } = configure();

    const req = controller.expectOne('/lab/login');
    expect(req.request.body).toEqual({ personaId: 'profesor' });
    req.flush(null);

    expect(service.status()).toBe('active');
    expect(service.personaId()).toBe('profesor');
    controller.verify();
  });

  it('tolera que el almacenamiento falle al leer la persona recordada', () => {
    installLocalStorage();
    vi.spyOn(globalThis.localStorage, 'getItem').mockImplementation(() => {
      throw new Error('bloqueado');
    });
    const { service, controller } = configure();

    controller.expectNone('/lab/login');
    expect(service.status()).toBe('anonymous');
  });

  it('tolera que el almacenamiento falle al guardar la persona', () => {
    const { service, controller } = configure();
    vi.spyOn(globalThis.localStorage, 'setItem').mockImplementation(() => {
      throw new Error('cuota');
    });
    service.login('profesor');
    controller.expectOne('/lab/login').flush(null);
    expect(service.status()).toBe('active');
  });
});
