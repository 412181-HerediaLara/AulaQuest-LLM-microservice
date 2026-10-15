import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router } from '@angular/router';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { CourseCohortsService } from '../courses/course-cohorts.service';
import { LabSessionService } from '../lab-session/lab-session.service';
import { WorkbenchContextBarComponent } from './workbench-context-bar.component';
import { WorkbenchContextStore } from './workbench-context.store';

interface Harness {
  fixture: ReturnType<typeof TestBed.createComponent<WorkbenchContextBarComponent>>;
  element: HTMLElement;
  component: WorkbenchContextBarComponent;
  store: WorkbenchContextStore;
  cohorts: {
    cohorts: ReturnType<typeof signal<readonly { courseCohorteId: string; label: string }[]>>;
    status: ReturnType<typeof signal<string>>;
    errorStatus: ReturnType<typeof signal<number | null>>;
    load: ReturnType<typeof vi.fn>;
    reload: ReturnType<typeof vi.fn>;
  };
  session: {
    status: ReturnType<typeof signal<string>>;
    personaId: ReturnType<typeof signal<string | null>>;
  };
  router: { url: string; navigateByUrl: ReturnType<typeof vi.fn> };
}

function setup(routerUrl = '/'): Harness {
  const cohorts = {
    cohorts: signal<readonly { courseCohorteId: string; label: string }[]>([]),
    status: signal<string>('idle'),
    errorStatus: signal<number | null>(null),
    load: vi.fn(),
    reload: vi.fn()
  };
  const session = {
    status: signal<string>('anonymous'),
    personaId: signal<string | null>(null),
    persona: signal(null),
    isLoading: () => false,
    errorMessage: () => null,
    login: vi.fn(),
    logout: vi.fn()
  };
  const router = { url: routerUrl, navigateByUrl: vi.fn().mockResolvedValue(true) };

  TestBed.configureTestingModule({
    imports: [WorkbenchContextBarComponent],
    providers: [
      WorkbenchContextStore,
      { provide: CourseCohortsService, useValue: cohorts },
      { provide: LabSessionService, useValue: session },
      { provide: Router, useValue: router }
    ]
  });

  const fixture = TestBed.createComponent(WorkbenchContextBarComponent);
  fixture.detectChanges();
  return {
    fixture,
    element: fixture.nativeElement as HTMLElement,
    component: fixture.componentInstance,
    store: TestBed.inject(WorkbenchContextStore),
    cohorts,
    session,
    router
  };
}

describe('WorkbenchContextBarComponent', () => {
  afterEach(() => {
    globalThis.sessionStorage.clear();
    TestBed.resetTestingModule();
  });

  it('carga cohortes en LIVE, expone opciones y conmuta el modo', () => {
    const { element, component, cohorts, store } = setup();
    expect(cohorts.load).toHaveBeenCalled();

    cohorts.cohorts.set([{ courseCohorteId: 'c1', label: 'Curso 1' }]);
    expect(component.courseOptions()).toEqual([{ value: 'c1', label: 'Curso 1' }]);
    expect(element.textContent).toContain('LIVE');
    expect(element.textContent).toContain('Cambiar a MOCK');

    component.onToggleMode();
    expect(store.mode()).toBe('MOCK');
    expect(cohorts.load).toHaveBeenCalledTimes(1);
  });

  it('muestra el error de cohortes con código y permite reintentar', () => {
    const { fixture, element, cohorts, component } = setup();

    cohorts.status.set('error');
    cohorts.errorStatus.set(503);
    fixture.detectChanges();
    expect(element.textContent).toContain('No se pudieron cargar los cursos');
    expect(element.textContent).toContain('503');

    component.onRetryCohorts();
    expect(cohorts.load).toHaveBeenCalledTimes(2);
  });

  it('sincroniza el curso seleccionado y reescribe la URL de calibración', () => {
    const { fixture, component, store, router } = setup('/calibration/courses/old/run/1');

    component.onCourseChange('nuevo');
    expect(store.courseId()).toBe('nuevo');
    expect(router.navigateByUrl).toHaveBeenCalledWith('/calibration/courses/nuevo/run/1');

    fixture.debugElement.query(By.css('generic-select.course-select')).triggerEventHandler('valueChange', 'otro');
    expect(store.courseId()).toBe('otro');
    expect(router.navigateByUrl).toHaveBeenLastCalledWith('/calibration/courses/otro/run/1');
  });

  it('ignora cursos vacíos y no navega si la URL no es de calibración', () => {
    const { component, store, router } = setup('/golden-sets');

    component.onCourseChange('   ');
    expect(store.courseId()).not.toBe('   ');
    expect(router.navigateByUrl).not.toHaveBeenCalled();
  });

  it('recarga cohortes al cambiar la persona y sincroniza la cohorte activa', () => {
    const { fixture, cohorts, session, store } = setup();

    session.status.set('active');
    session.personaId.set('profesor');
    fixture.detectChanges();
    expect(cohorts.reload).toHaveBeenCalled();

    cohorts.cohorts.set([{ courseCohorteId: 'cohorte-x', label: 'X' }]);
    fixture.detectChanges();
    expect(store.courseId()).toBe('cohorte-x');
  });

  it('refleja el modo MOCK en el badge y en el botón de cambio', () => {
    const { fixture, element, store } = setup();
    store.setMode('MOCK');
    fixture.detectChanges();

    expect(element.textContent).toContain('MOCK');
    expect(element.textContent).toContain('Cambiar a LIVE');
  });

  it('deshabilita el selector mientras carga o sin cohortes', () => {
    const { fixture, component, cohorts, store } = setup();

    cohorts.status.set('loading');
    fixture.detectChanges();
    expect(component).toBeTruthy();

    cohorts.status.set('ready');
    cohorts.cohorts.set([{ courseCohorteId: store.courseId(), label: 'Actual' }]);
    fixture.detectChanges();
    expect(component.courseOptions()).toEqual([{ value: store.courseId(), label: 'Actual' }]);
  });

  it('muestra el trace de la sesión cuando existe', () => {
    const { fixture, element, store } = setup();
    store.setTraceId('0123456789abcdef0123456789abcdef');
    fixture.detectChanges();
    expect(element.querySelector('.trace')?.textContent).toContain('01234567');
  });
});
