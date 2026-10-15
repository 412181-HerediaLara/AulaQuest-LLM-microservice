import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type { CalibrationDraft } from '../models/calibration.models';
import { CalibrationDraftApiService } from './calibration-draft-api.service';
import { SubcalibrationStore, buildBaseline, parseSkillKeys } from './subcalibration-store';
import { installLocalStorage } from '../../../../testing/local-storage';

const draft = (overrides: Partial<CalibrationDraft> = {}): CalibrationDraft => ({
  draftId: 'd-1',
  courseId: 'c-1',
  challengeId: 'ch-1',
  targetType: 'CHALLENGE',
  revision: 0,
  state: 'DRAFT',
  baseline: buildBaseline({ rubricVersionId: null, goldenSetVersionId: null, skillKeys: ['clarity'] }),
  createdAt: '2026-10-11T00:00:00Z',
  updatedAt: '2026-10-11T00:01:00Z',
  ...overrides
});
const selection = { rubricVersionId: 'rub-1', goldenSetVersionId: 'gs-1', skillKeys: ['clarity'] };

function build(api: Partial<Record<keyof CalibrationDraftApiService, unknown>> = {}) {
  const mock = {
    createDraft: vi.fn(() => of(draft())),
    updateDraft: vi.fn(() => of(draft({ revision: 1 }))),
    getDraft: vi.fn(() => of(draft())),
    getResources: vi.fn(() => of({ rubricVersionId: 'rub-1', goldenSetVersionId: 'gs-1' })),
    ...api
  };
  TestBed.configureTestingModule({ providers: [
    { provide: CalibrationDraftApiService, useValue: mock },
    { provide: WorkbenchContextStore, useValue: { actorId: () => 'teacher-1' } }
  ] });
  return { store: TestBed.inject(SubcalibrationStore), mock };
}

describe('SubcalibrationStore', () => {
  beforeEach(() => { installLocalStorage(); localStorage.clear(); });

  it('el baseline es JSON de texto y las skills se recuperan de él', () => {
    expect(JSON.parse(buildBaseline(selection))).toEqual({ source: 'workbench-subcalibration', skillKeys: ['clarity'] });
    expect(parseSkillKeys(buildBaseline(selection))).toEqual(['clarity']);
    expect(parseSkillKeys('no es json')).toEqual([]);
    expect(parseSkillKeys('{"skillKeys":"x"}')).toEqual([]);
    expect(parseSkillKeys('{"skillKeys":["a",1]}')).toEqual(['a']);
  });

  it('conserva el puntero local si falla la red al recuperar el borrador', async () => {
    const key = 'wb.subcalibration-draft.teacher-1.c-1.ch-1';
    localStorage.setItem(key, 'd-9');
    const { store } = build({
      getDraft: vi.fn(() => throwError(() => new HttpErrorResponse({ status: 503, statusText: 'Unavailable' })))
    });

    await store.load('c-1', 'ch-1');

    expect(localStorage.getItem(key)).toBe('d-9');
    expect(store.error()).toContain('Conservamos su referencia');
  });

  it('la primera vez crea el borrador y recuerda su id; después actualiza con la revisión', async () => {
    const { store, mock } = build();

    expect(await store.save('c-1', 'ch-1', selection)).toBe(true);
    expect(mock.createDraft).toHaveBeenCalledWith('c-1', 'ch-1', expect.any(String), expect.objectContaining({ rubricVersionId: 'rub-1', challengeId: 'ch-1' }));
    expect(localStorage.getItem('wb.subcalibration-draft.teacher-1.c-1.ch-1')).toBe('d-1');
    expect(store.selection()).toEqual(selection);
    expect(store.savedAt()).toBe('2026-10-11T00:01:00Z');

    await store.save('c-1', 'ch-1', { ...selection, goldenSetVersionId: 'gs-2' });
    expect(mock.updateDraft).toHaveBeenCalledWith('c-1', 'd-1', 0, expect.any(String), expect.objectContaining({ goldenSetVersionId: 'gs-2' }));
  });

  it('si la revisión quedó vieja (409) toma la vigente y reintenta una vez', async () => {
    const conflict = new HttpErrorResponse({ status: 409 });
    const updateDraft = vi.fn().mockReturnValueOnce(throwError(() => conflict)).mockReturnValueOnce(of(draft({ revision: 6 })));
    const { store, mock } = build({ updateDraft, getDraft: vi.fn(() => of(draft({ revision: 5 }))) });
    await store.save('c-1', 'ch-1', selection);

    expect(await store.save('c-1', 'ch-1', selection)).toBe(true);

    expect(mock.getDraft).toHaveBeenCalledWith('c-1', 'd-1');
    expect(updateDraft).toHaveBeenLastCalledWith('c-1', 'd-1', 5, expect.any(String), expect.any(Object));
  });

  it('un error al guardar se explica en español sin la URL y no marca guardado', async () => {
    const { store } = build({ createDraft: vi.fn(() => throwError(() => new HttpErrorResponse({ status: 403, url: 'http://interna/x' }))) });

    expect(await store.save('c-1', 'ch-1', selection)).toBe(false);

    expect(store.error()).toContain('no tiene permiso');
    expect(store.error()).not.toContain('http');
    expect(store.savedAt()).toBeNull();
    expect(store.saving()).toBe(false);
  });

  it('usa el detalle del backend cuando lo trae y un texto genérico si no es un error HTTP', async () => {
    const withDetail = build({ createDraft: vi.fn(() => throwError(() => new HttpErrorResponse({ status: 422, error: { detail: 'Golden Set incompleto' } }))) });
    await withDetail.store.save('c-1', 'ch-1', selection);
    expect(withDetail.store.error()).toBe('Golden Set incompleto');
  });

  it('recupera el borrador guardado con su selección y sus skills', async () => {
    localStorage.setItem('wb.subcalibration-draft.teacher-1.c-1.ch-1', 'd-1');
    const { store } = build();

    await store.load('c-1', 'ch-1');

    expect(store.selection()).toEqual(selection);
    expect(store.loading()).toBe(false);
  });

  it('sin borrador recordado empieza de cero sin llamar al backend', async () => {
    const { store, mock } = build();

    await store.load('c-1', 'ch-1');

    expect(store.selection()).toBeNull();
    expect(mock.getDraft).not.toHaveBeenCalled();
  });

  it('olvida un borrador consumido, abandonado o que ya no se puede leer', async () => {
    localStorage.setItem('wb.subcalibration-draft.teacher-1.c-1.ch-1', 'd-1');
    const consumed = build({ getDraft: vi.fn(() => of(draft({ state: 'CONSUMED' }))) });
    await consumed.store.load('c-1', 'ch-1');
    expect(consumed.store.selection()).toBeNull();
    expect(localStorage.getItem('wb.subcalibration-draft.teacher-1.c-1.ch-1')).toBeNull();
  });

  it('tolera recursos sin rúbrica ni Golden Set', async () => {
    localStorage.setItem('wb.subcalibration-draft.teacher-1.c-1.ch-1', 'd-1');
    const { store } = build({ getResources: vi.fn(() => of({})) });

    await store.load('c-1', 'ch-1');

    expect(store.selection()).toEqual({ rubricVersionId: null, goldenSetVersionId: null, skillKeys: ['clarity'] });
  });

  it('explica un fallo no HTTP al guardar', async () => {
    const { store } = build({ createDraft: vi.fn(() => throwError(() => new Error('boom'))) });

    expect(await store.save('c-1', 'ch-1', selection)).toBe(false);
    expect(store.error()).toBe('No se pudo guardar la subcalibración.');
  });

  it('propaga un fallo de actualización que no sea un conflicto de revisión', async () => {
    const updateDraft = vi.fn(() => throwError(() => new HttpErrorResponse({ status: 500, statusText: 'Server Error' })));
    const { store } = build({ updateDraft });
    await store.save('c-1', 'ch-1', selection);

    expect(await store.save('c-1', 'ch-1', selection)).toBe(false);
    expect(store.error()).toContain('error temporal');
  });

  it('un borrador ilegible no bloquea: se olvida y se empieza de cero', async () => {
    TestBed.resetTestingModule();
    localStorage.setItem('wb.subcalibration-draft.teacher-1.c-1.ch-1', 'd-9');
    const { store } = build({ getDraft: vi.fn(() => throwError(() => new HttpErrorResponse({ status: 404 }))) });

    await store.load('c-1', 'ch-1');

    expect(store.selection()).toBeNull();
    expect(localStorage.getItem('wb.subcalibration-draft.teacher-1.c-1.ch-1')).toBeNull();
  });
});
