import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import {
  DATA_SOURCE_MODE,
  type DataSourceMode
} from '../config/data-source.token';
import {
  DEFAULT_COURSE_COHORTE_ID,
  DEFAULT_TEACHER_ACTOR_ID
} from '../config/workbench-config';
import { ProblemDetail } from '../http/problem-detail.model';
import {
  WORKBENCH_CONTEXT_STORAGE_KEYS,
  WorkbenchContextStore
} from './workbench-context.store';

describe('WorkbenchContextStore', () => {
  beforeEach(() => {
    globalThis.sessionStorage.clear();
  });

  afterEach(() => {
    globalThis.sessionStorage.clear();
  });

  it('inicia con los valores por defecto cuando no hay nada en sessionStorage', () => {
    TestBed.configureTestingModule({
      providers: [WorkbenchContextStore]
    });
    const store = TestBed.inject(WorkbenchContextStore);

    expect(store.mode()).toBe('LIVE');
    expect(store.isLive()).toBe(true);
    expect(store.isMock()).toBe(false);
    expect(store.courseId()).toBe(DEFAULT_COURSE_COHORTE_ID);
    expect(store.actorId()).toBe(DEFAULT_TEACHER_ACTOR_ID);
    expect(store.activeProblem()).toBeNull();
    expect(store.hasProblem()).toBe(false);
    expect(store.traceId()).toBeNull();
  });

  it('respeta el modo provisto por DATA_SOURCE_MODE si no hay valor en sessionStorage', () => {
    TestBed.configureTestingModule({
      providers: [
        WorkbenchContextStore,
        { provide: DATA_SOURCE_MODE, useValue: 'MOCK' as DataSourceMode }
      ]
    });
    const store = TestBed.inject(WorkbenchContextStore);

    expect(store.mode()).toBe('MOCK');
    expect(store.isMock()).toBe(true);
    expect(store.isLive()).toBe(false);
  });

  it('recupera curso, actor y modo desde sessionStorage si ya existían', () => {
    globalThis.sessionStorage.setItem(WORKBENCH_CONTEXT_STORAGE_KEYS.mode, 'MOCK');
    globalThis.sessionStorage.setItem(WORKBENCH_CONTEXT_STORAGE_KEYS.courseId, 'curso-custom-123');
    globalThis.sessionStorage.setItem(WORKBENCH_CONTEXT_STORAGE_KEYS.actorId, 'actor-custom-456');

    TestBed.configureTestingModule({
      providers: [WorkbenchContextStore]
    });
    const store = TestBed.inject(WorkbenchContextStore);

    expect(store.mode()).toBe('MOCK');
    expect(store.courseId()).toBe('curso-custom-123');
    expect(store.actorId()).toBe('actor-custom-456');
  });

  it('permite cambiar el modo y persiste en sessionStorage', () => {
    TestBed.configureTestingModule({
      providers: [WorkbenchContextStore]
    });
    const store = TestBed.inject(WorkbenchContextStore);

    store.setMode('MOCK');
    expect(store.mode()).toBe('MOCK');
    expect(globalThis.sessionStorage.getItem(WORKBENCH_CONTEXT_STORAGE_KEYS.mode)).toBe('MOCK');

    store.toggleMode();
    expect(store.mode()).toBe('LIVE');
    expect(globalThis.sessionStorage.getItem(WORKBENCH_CONTEXT_STORAGE_KEYS.mode)).toBe('LIVE');
  });

  it('permite cambiar courseId y actorId ignorando strings vacíos o con solo espacios', () => {
    TestBed.configureTestingModule({
      providers: [WorkbenchContextStore]
    });
    const store = TestBed.inject(WorkbenchContextStore);

    store.setCourseId('  curso-nuevo  ');
    expect(store.courseId()).toBe('curso-nuevo');
    expect(globalThis.sessionStorage.getItem(WORKBENCH_CONTEXT_STORAGE_KEYS.courseId)).toBe('curso-nuevo');

    store.setCourseId('   ');
    expect(store.courseId()).toBe('curso-nuevo');

    store.setActorId('  actor-nuevo  ');
    expect(store.actorId()).toBe('actor-nuevo');
    expect(globalThis.sessionStorage.getItem(WORKBENCH_CONTEXT_STORAGE_KEYS.actorId)).toBe('actor-nuevo');

    store.setActorId('   ');
    expect(store.actorId()).toBe('actor-nuevo');
  });

  it('gestiona activeProblem y traceId correctamente', () => {
    TestBed.configureTestingModule({
      providers: [WorkbenchContextStore]
    });
    const store = TestBed.inject(WorkbenchContextStore);

    const problem: ProblemDetail = {
      type: 'about:blank',
      title: 'Bad Request',
      status: 400,
      detail: 'Error de prueba'
    };

    store.setActiveProblem(problem);
    expect(store.activeProblem()).toEqual(problem);
    expect(store.hasProblem()).toBe(true);

    store.setTraceId('trace-12345');
    expect(store.traceId()).toBe('trace-12345');

    store.clearActiveProblem();
    expect(store.activeProblem()).toBeNull();
    expect(store.hasProblem()).toBe(false);
  });

  it('reset() restaura los valores oficiales por defecto y limpia sessionStorage', () => {
    TestBed.configureTestingModule({
      providers: [WorkbenchContextStore]
    });
    const store = TestBed.inject(WorkbenchContextStore);

    store.setMode('MOCK');
    store.setCourseId('curso-x');
    store.setActorId('actor-y');
    store.setTraceId('trace-z');
    store.setActiveProblem({ type: 'err', title: 'error', status: 500 });

    store.reset();

    expect(store.mode()).toBe('LIVE');
    expect(store.courseId()).toBe(DEFAULT_COURSE_COHORTE_ID);
    expect(store.actorId()).toBe(DEFAULT_TEACHER_ACTOR_ID);
    expect(store.activeProblem()).toBeNull();
    expect(store.traceId()).toBeNull();
    expect(globalThis.sessionStorage.getItem(WORKBENCH_CONTEXT_STORAGE_KEYS.mode)).toBeNull();
    expect(globalThis.sessionStorage.getItem(WORKBENCH_CONTEXT_STORAGE_KEYS.courseId)).toBeNull();
    expect(globalThis.sessionStorage.getItem(WORKBENCH_CONTEXT_STORAGE_KEYS.actorId)).toBeNull();
  });
});
