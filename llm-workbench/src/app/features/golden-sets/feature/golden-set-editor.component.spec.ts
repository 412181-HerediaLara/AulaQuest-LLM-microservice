import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router } from '@angular/router';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type { GoldenSetCaseDetail, GoldenSetDetail, ImportBatch } from '../models/golden-set.models';
import { GoldenSetStore } from '../data-access/golden-set.store';
import { GoldenSetEditorComponent } from './golden-set-editor.component';

function makeCase(id: string, order: number): GoldenSetCaseDetail {
  return {
    id,
    order,
    author: 'author-1',
    reviewState: 'DRAFT',
    source: 'MANUAL',
    transcript: [
      { role: 'STUDENT', content: 'Pregunta' },
      { role: 'TUTOR', content: 'Respuesta' }
    ],
    referenceScores: { AUTONOMY: 80, CLARITY: 80 }
  };
}

function makeDetail(overrides: Partial<GoldenSetDetail> = {}): GoldenSetDetail {
  return {
    id: 'gs-1',
    familyId: 'fam-1',
    name: 'Golden Set Demo',
    version: 2,
    state: 'DRAFT',
    cases: [],
    ...overrides
  };
}

function setup(detail: GoldenSetDetail | null) {
  const store = {
    selectedDetail: signal(detail),
    selectSet: vi.fn().mockResolvedValue(undefined),
    addCase: vi.fn().mockResolvedValue(undefined),
    updateCase: vi.fn().mockResolvedValue(undefined),
    publish: vi.fn().mockResolvedValue(undefined),
    createAndValidateBatch: vi.fn().mockResolvedValue({ id: 'batch-1', state: 'READY' } as ImportBatch),
    commitBatch: vi.fn().mockResolvedValue(undefined)
  };
  const router = { navigate: vi.fn().mockResolvedValue(true) };
  TestBed.configureTestingModule({
    imports: [GoldenSetEditorComponent],
    providers: [
      { provide: Router, useValue: router },
      { provide: WorkbenchContextStore, useValue: { actorId: () => 'teacher-1' } },
      { provide: GoldenSetStore, useValue: store }
    ]
  });
  const fixture = TestBed.createComponent(GoldenSetEditorComponent);
  fixture.componentRef.setInput('versionId', 'gs-1');
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, store, router };
}

describe('GoldenSetEditorComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('selecciona el detalle al inicializar y muestra el spinner sin detalle', () => {
    const { element, store } = setup(null);
    expect(store.selectSet).toHaveBeenCalledWith('gs-1');
    expect(element.querySelector('generic-spinner')).not.toBeNull();
  });

  it('muestra advertencia con menos de tres casos en borrador', () => {
    const { element } = setup(makeDetail({ cases: [makeCase('c1', 0)] }));
    expect(element.textContent).toContain('Requisito de publicación');
    expect(element.textContent).toContain('1 casos');
  });

  it('muestra el estado vacío cuando no hay casos', () => {
    const { element } = setup(makeDetail({ cases: [] }));
    expect(element.querySelector('generic-empty-state')).not.toBeNull();
    expect(element.textContent).toContain('No hay casos');
  });

  it('lista casos con transcripción y puntajes, habilitando publicar entre 3 y 5 casos', () => {
    const { element, component } = setup(makeDetail({
      cases: [makeCase('c1', 0), makeCase('c2', 1), makeCase('c3', 2)]
    }));

    expect(component.canPublish()).toBe(true);
    expect(element.querySelectorAll('.case-card')).toHaveLength(3);
    expect(element.querySelectorAll('.chat-bubble')).toHaveLength(6);
    expect(element.textContent).toContain('Caso #1');
    expect(element.textContent).toContain('AUTONOMY');
    expect(element.querySelector('.editor-header generic-badge')?.textContent).toContain('DRAFT');
  });

  it('no permite publicar un set publicado ni con más de cinco casos', () => {
    const published = setup(makeDetail({ state: 'PUBLISHED', cases: [makeCase('c1', 0)] }));
    expect(published.component.canPublish()).toBe(false);
    TestBed.resetTestingModule();

    const many = setup(makeDetail({
      cases: Array.from({ length: 6 }, (_unused, index) => makeCase(`c${index}`, index))
    }));
    expect(many.component.canPublish()).toBe(false);
  });

  it('navega de vuelta a la lista', () => {
    const { component, router } = setup(makeDetail());
    component.goBack();
    expect(router.navigate).toHaveBeenCalledWith(['/golden-sets']);
  });

  it('abre y cierra el diálogo de caso, alternando entre nuevo y edición', () => {
    const { fixture, element, component } = setup(makeDetail({ cases: [makeCase('c1', 0)] }));

    component.newCase();
    fixture.detectChanges();
    expect(component.showCaseDialog()).toBe(true);
    expect(component.editingCase()).toBeNull();

    component.closeCaseDialog();
    fixture.detectChanges();
    expect(component.showCaseDialog()).toBe(false);

    component.editCase(makeCase('c1', 0));
    fixture.detectChanges();
    expect(component.editingCase()?.id).toBe('c1');
    expect(element.querySelector('wb-case-form-dialog')).not.toBeNull();
  });

  it('agrega un caso nuevo y actualiza uno existente cerrando el diálogo', async () => {
    const { component, store } = setup(makeDetail());
    const input = { transcript: [], author: 'teacher-1', referenceScores: { AUTONOMY: 80 } };

    await component.onSaveCase({ caseId: null, input });
    expect(store.addCase).toHaveBeenCalledWith('gs-1', input);
    expect(component.showCaseDialog()).toBe(false);

    await component.onSaveCase({ caseId: 'c1', input });
    expect(store.updateCase).toHaveBeenCalledWith('gs-1', 'c1', input);
  });

  it('publica solo cuando la versión cumple la regla de casos', () => {
    const { component, store } = setup(makeDetail({
      cases: [makeCase('c1', 0), makeCase('c2', 1), makeCase('c3', 2)]
    }));

    component.onPublish();
    expect(store.publish).toHaveBeenCalledWith('gs-1');
  });

  it('no publica cuando no se cumple la regla', () => {
    const { component, store } = setup(makeDetail({ cases: [] }));
    component.onPublish();
    expect(store.publish).not.toHaveBeenCalled();
  });

  it('importa un lote listo y confirma, cerrando el diálogo', async () => {
    const { fixture, component, store } = setup(makeDetail());
    component.showImportDialog.set(true);
    fixture.detectChanges();

    component.onImportBatch({ format: 'JSON', rows: [{ a: 1 }] });
    await Promise.resolve();
    await Promise.resolve();
    await Promise.resolve();

    expect(store.createAndValidateBatch).toHaveBeenCalledWith('gs-1', 'JSON', [{ a: 1 }], expect.any(String));
    expect(store.commitBatch).toHaveBeenCalledWith('batch-1', 'gs-1');
    expect(component.showImportDialog()).toBe(false);
  });

  it('reporta el estado del lote cuando no queda READY y no lo confirma', async () => {
    const { fixture, component, store, element } = setup(makeDetail());
    store.createAndValidateBatch.mockResolvedValueOnce({ id: 'b2', state: 'FAILED' } as ImportBatch);
    component.showImportDialog.set(true);
    fixture.detectChanges();

    component.onImportBatch({ format: 'JSON', rows: [] });
    await Promise.resolve();
    await Promise.resolve();

    expect(store.commitBatch).not.toHaveBeenCalled();
    expect(component.importError()).toContain('FAILED');
    fixture.detectChanges();
    expect(element.textContent).toContain('No se pudo importar');
  });

  it('captura el error de validación del lote', async () => {
    const { component, store } = setup(makeDetail());
    store.createAndValidateBatch.mockRejectedValueOnce(new Error('red caída'));
    component.onImportBatch({ format: 'JSON', rows: [] });
    await Promise.resolve();
    await Promise.resolve();
    expect(component.importError()).toBe('red caída');
  });

  it('usa un mensaje genérico si el error de importación no es Error', async () => {
    const { component, store } = setup(makeDetail());
    store.createAndValidateBatch.mockRejectedValueOnce('boom');
    component.onImportBatch({ format: 'JSON', rows: [] });
    await Promise.resolve();
    await Promise.resolve();
    expect(component.importError()).toContain('No se pudo completar la importación');
  });
});

describe('GoldenSetEditorComponent · eventos de plantilla', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('abre importación y caso nuevo, y navega con el botón volver', () => {
    const { fixture, component, router } = setup(makeDetail());

    fixture.debugElement.query(By.css('.header-left generic-button')).nativeElement.click();
    expect(router.navigate).toHaveBeenCalledWith(['/golden-sets']);

    const headerButtons = fixture.debugElement.queryAll(By.css('.header-actions generic-button'));
    (headerButtons[0]?.nativeElement as HTMLElement).click();
    expect(component.showImportDialog()).toBe(true);

    fixture.detectChanges();
    (headerButtons[1]?.nativeElement as HTMLElement).click();
    expect(component.showCaseDialog()).toBe(true);
  });

  it('publica desde el botón del header cuando la regla se cumple', () => {
    const { fixture, component, store } = setup(makeDetail({
      cases: [makeCase('c1', 0), makeCase('c2', 1), makeCase('c3', 2)]
    }));

    const publishButton = fixture.debugElement.queryAll(By.css('.header-actions generic-button'))[2];
    (publishButton?.nativeElement as HTMLElement).click();
    expect(store.publish).toHaveBeenCalledWith('gs-1');
    expect(component).toBeTruthy();
  });

  it('propaga el guardado y la cancelación del diálogo de caso', () => {
    const { fixture, store } = setup(makeDetail());
    fixture.componentInstance.showCaseDialog.set(true);
    fixture.detectChanges();

    const dialog = fixture.debugElement.query(By.css('wb-case-form-dialog'));
    const input = { transcript: [], author: 'teacher-1', referenceScores: { AUTONOMY: 80 } };
    dialog.triggerEventHandler('save', { caseId: null, input });
    expect(store.addCase).toHaveBeenCalled();

    dialog.triggerEventHandler('cancelRequested', undefined);
    expect(fixture.componentInstance.showCaseDialog()).toBe(false);
  });

  it('cancela la importación limpiando el error', () => {
    const { fixture, component } = setup(makeDetail());
    component.showImportDialog.set(true);
    component.importError.set('fallo previo');
    fixture.detectChanges();

    fixture.debugElement.query(By.css('wb-batch-import-dialog')).triggerEventHandler('cancelRequested', undefined);
    expect(component.showImportDialog()).toBe(false);
    expect(component.importError()).toBeNull();
  });
});
