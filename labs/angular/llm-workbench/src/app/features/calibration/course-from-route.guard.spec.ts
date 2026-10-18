import { TestBed } from '@angular/core/testing';
import type { ActivatedRouteSnapshot } from '@angular/router';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { WORKBENCH_CONTEXT_STORAGE_KEYS, WorkbenchContextStore } from '../../core/context/workbench-context.store';
import { courseFromRouteGuard } from './course-from-route.guard';

function snapshotWithCourse(courseId: string | null): ActivatedRouteSnapshot {
  const params = courseId === null ? {} : { courseId };
  return { paramMap: { get: (key: string) => (params as Record<string, string>)[key] ?? null } } as unknown as ActivatedRouteSnapshot;
}

describe('courseFromRouteGuard', () => {
  beforeEach(() => {
    globalThis.sessionStorage.clear();
    TestBed.configureTestingModule({});
  });

  afterEach(() => {
    globalThis.sessionStorage.clear();
  });

  it('copia el courseId de la URL al contexto y permite la navegación', () => {
    const cohorteUrl = '00000000-0000-4000-8000-000000000201';

    const result = TestBed.runInInjectionContext(() =>
      courseFromRouteGuard(snapshotWithCourse(cohorteUrl), {} as never)
    );

    expect(result).toBe(true);
    expect(TestBed.inject(WorkbenchContextStore).courseId()).toBe(cohorteUrl);
    expect(globalThis.sessionStorage.getItem(WORKBENCH_CONTEXT_STORAGE_KEYS.courseId)).toBe(cohorteUrl);
  });

  it('no cambia el contexto cuando la ruta no tiene courseId', () => {
    const store = TestBed.inject(WorkbenchContextStore);
    const antes = store.courseId();

    const result = TestBed.runInInjectionContext(() =>
      courseFromRouteGuard(snapshotWithCourse(null), {} as never)
    );

    expect(result).toBe(true);
    expect(store.courseId()).toBe(antes);
  });
});
