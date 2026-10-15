import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { of, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { GoldenSetStore } from '../../golden-sets/data-access/golden-set.store';
import { CaseFormDialogComponent } from '../../golden-sets/ui/case-form-dialog.component';
import type {
  CourseGoldenSetView,
  GoldenSetCaseDetail,
  GoldenSetCaseInput,
  GoldenSetDetail
} from '../../golden-sets/models/golden-set.models';
import { RubricPackApiService } from '../data-access/rubric-pack-api.service';
import { RubricPackGoldenSetStepComponent } from './rubric-pack-golden-set-step.component';

function view(id: string, name: string, caseCount = 1, state: CourseGoldenSetView['state'] = 'PUBLISHED'): CourseGoldenSetView {
  return {
    id,
    familyId: 'family-1',
    name,
    version: 1,
    state,
    cases: Array.from({ length: caseCount }, (_unused, index) => ({
      id: `${id}-case-${index}`,
      order: index,
      author: 'author-1',
      reviewState: 'DRAFT' as const
    }))
  };
}

function caseDetail(id: string, scores: Record<string, number>, order = 0): GoldenSetCaseDetail {
  return { id, order, author: 'a', reviewState: 'DRAFT', transcript: [], source: 'MANUAL', referenceScores: scores };
}

function detail(id: string, cases: readonly GoldenSetCaseDetail[], state: GoldenSetDetail['state'] = 'DRAFT'): GoldenSetDetail {
  return { id, familyId: 'family-1', name: 'Golden', version: 1, state, cases };
}

const input: GoldenSetCaseInput = { transcript: [], author: 'author-1', referenceScores: { foco: 70, rigor: 80 } };

interface BuildOptions {
  sets?: readonly CourseGoldenSetView[];
  publishedSets?: readonly CourseGoldenSetView[];
  details?: readonly GoldenSetDetail[];
  derive?: unknown;
  createDraft?: unknown;
}

function build(options: BuildOptions = {}) {
  const selectedDetail = signal<GoldenSetDetail | null>(null);
  const details = options.details ?? [];
  const store = {
    sets: signal<readonly CourseGoldenSetView[]>(options.sets ?? []),
    publishedSets: signal<readonly CourseGoldenSetView[]>(options.publishedSets ?? []),
    selectedDetail,
    loadSets: vi.fn(async () => {}),
    selectSet: vi.fn(async (id: string) => {
      const found = details.find((item) => item.id === id);
      selectedDetail.set(found ?? null);
    }),
    createDraft: options.createDraft ?? vi.fn(async () => view('new-draft', 'Nuevo', 0, 'DRAFT')),
    addCase: vi.fn(async () => {}),
    updateCase: vi.fn(async () => {}),
    publish: vi.fn(async () => {}),
    loadDetailsBatch: vi.fn(async () => details)
  };
  const packsApi = { deriveGoldenSet: options.derive ?? vi.fn(() => of(view('derived-1', 'Derivado', 3, 'DRAFT'))) };
  TestBed.configureTestingModule({
    providers: [
      { provide: WorkbenchContextStore, useValue: { courseId: () => 'course-1' } },
      { provide: GoldenSetStore, useValue: store },
      { provide: RubricPackApiService, useValue: packsApi }
    ]
  });
  const fixture = TestBed.createComponent(RubricPackGoldenSetStepComponent);
  fixture.componentRef.setInput('packVersionId', 'pack-1');
  fixture.componentRef.setInput('dimensionKeys', ['foco', 'rigor']);
  const ready = vi.fn();
  fixture.componentInstance.ready.subscribe(ready);
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, store, selectedDetail, packsApi, ready };
}

type Built = ReturnType<typeof build>;

async function init(built: Built): Promise<void> {
  built.fixture.detectChanges();
  await built.component.ngOnInit();
  built.fixture.detectChanges();
}

function buttonWithText(element: HTMLElement, text: string): HTMLElement {
  const match = Array.from(element.querySelectorAll('generic-button')).find((node) =>
    (node.textContent ?? '').includes(text)
  );
  if (!match) {
    throw new Error(`No se encontró un botón con texto "${text}"`);
  }
  return match as HTMLElement;
}

function typeInto(host: Element, value: string): void {
  const control = host.querySelector('input,textarea') as HTMLInputElement | null;
  if (!control) {
    throw new Error('El control no tiene input');
  }
  control.value = value;
  control.dispatchEvent(new Event('input'));
}

describe('RubricPackGoldenSetStepComponent · modo selección', () => {
  it('ofrece crear el primer Golden Set cuando el curso no tiene ninguno', async () => {
    const built = build();
    await init(built);

    expect(built.element.querySelector('generic-empty-state')).not.toBeNull();
    built.component.newGoldenSetName.set('Pack nuevo');
    built.fixture.detectChanges();
    expect(built.component.newGoldenSetName()).toBe('Pack nuevo');

    buttonWithText(built.element, 'Crear Golden Set para este pack').click();
    await built.fixture.whenStable();
    built.fixture.detectChanges();
    expect(built.store.createDraft).toHaveBeenCalledWith({ name: 'Pack nuevo' });
    expect(built.component.mode()).toBe('complete-cases');
  });

  it('monta el input del nombre dentro del empty state y habilita crear con ese nombre', async () => {
    const built = build();
    await init(built);

    const emptyState = built.element.querySelector('generic-empty-state') as HTMLElement;
    expect(emptyState).not.toBeNull();

    const nameInput = emptyState.querySelector('.gs-step__create generic-input');
    expect(nameInput).not.toBeNull();

    const createButton = buttonWithText(built.element, 'Crear Golden Set para este pack');
    const nativeButton = createButton.querySelector('button') as HTMLButtonElement;
    expect(nativeButton.disabled).toBe(true);

    typeInto(nameInput as Element, 'Golden Set del pack');
    built.fixture.detectChanges();

    expect(built.component.newGoldenSetName()).toBe('Golden Set del pack');
    expect(nativeButton.disabled).toBe(false);

    nativeButton.click();
    await built.fixture.whenStable();
    built.fixture.detectChanges();

    expect(built.store.createDraft).toHaveBeenCalledWith({ name: 'Golden Set del pack' });
  });

  it('distingue los Golden Sets listos de los que sirven como base y permite crear uno nuevo', async () => {
    const readyView = view('gs-ready', 'Completo');
    const baseView = view('gs-base', 'Base');
    const built = build({
      sets: [readyView, baseView],
      publishedSets: [readyView, baseView],
      details: [detail('gs-ready', [caseDetail('c1', { foco: 70, rigor: 80 })]), detail('gs-base', [caseDetail('c1', { foco: 70 })])]
    });
    await init(built);

    expect(built.component.readySets()).toHaveLength(1);
    expect(built.component.incompleteSets()).toHaveLength(1);
    expect(built.element.textContent).toContain('Golden Sets listos para este pack');
    expect(built.element.textContent).toContain('Golden Sets que podés usar como base');

    buttonWithText(built.element, 'Usar este').click();
    expect(built.ready).toHaveBeenCalledWith({ goldenSetVersionId: 'gs-ready' });

    built.component.derivingFrom.set('gs-base');
    built.fixture.detectChanges();
    expect(built.element.textContent).toContain('Preparando…');
    built.component.derivingFrom.set(null);
    built.fixture.detectChanges();

    buttonWithText(built.element, 'Usar como base y adaptar puntajes').click();
    await built.fixture.whenStable();
    built.fixture.detectChanges();
    expect(built.component.mode()).toBe('complete-cases');
    expect(built.component.workingVersionId()).toBe('derived-1');
  });

  it('usa el mensaje por defecto cuando derivar falla sin un Error', async () => {
    const built = build({
      sets: [view('gs-base', 'Base')],
      publishedSets: [view('gs-base', 'Base')],
      details: [detail('gs-base', [caseDetail('c1', { foco: 70 })])],
      derive: vi.fn(() => throwError(() => 'nope'))
    });
    await init(built);
    await built.component.deriveFrom('gs-base');

    expect(built.component.error()).toBe('No se pudo derivar el Golden Set.');
  });

  it('crea un Golden Set con el nombre del formulario inferior', async () => {
    const built = build({ sets: [view('gs-1', 'Uno')], publishedSets: [view('gs-1', 'Uno')], details: [detail('gs-1', [caseDetail('c1', { foco: 70, rigor: 80 })])] });
    await init(built);

    const nameInput = built.element.querySelector('.gs-step__create generic-input') as Element;
    typeInto(nameInput, 'Nuevo desde el cuerpo');
    built.fixture.detectChanges();

    buttonWithText(built.element, 'Crear Golden Set').click();
    await built.fixture.whenStable();
    expect(built.store.createDraft).toHaveBeenCalledWith({ name: 'Nuevo desde el cuerpo' });
  });

  it('muestra el error cuando no se pudieron cargar los detalles', async () => {
    const failing = build({
      sets: [view('gs-1', 'Uno')],
      publishedSets: [view('gs-1', 'Uno')],
      details: []
    });
    failing.store.loadDetailsBatch = vi.fn(async () => {
      throw new Error('boom');
    });
    await init(failing);
    failing.fixture.detectChanges();

    expect(failing.element.querySelector('generic-callout')?.textContent).toContain('No se pudieron cargar');
    expect(failing.component.publishedSets()).toHaveLength(1);
  });

  it('expone el error al derivar un Golden Set', async () => {
    const built = build({
      sets: [view('gs-base', 'Base')],
      publishedSets: [view('gs-base', 'Base')],
      details: [detail('gs-base', [caseDetail('c1', { foco: 70 })])],
      derive: vi.fn(() => throwError(() => new Error('sin permiso')))
    });
    await init(built);
    await built.component.deriveFrom('gs-base');
    built.fixture.detectChanges();

    expect(built.component.error()).toBe('sin permiso');
    expect(built.element.querySelector('generic-callout')?.textContent).toContain('sin permiso');
  });

  it('ignora un nombre vacío y reporta el fallo al crear', async () => {
    const built = build({ createDraft: vi.fn(async () => { throw new Error('boom'); }) });
    await built.component.createNew();
    expect(built.store.createDraft).not.toHaveBeenCalled();

    built.component.newGoldenSetName.set('Algo');
    await built.component.createNew();
    expect(built.component.error()).toBe('boom');
  });

  it('usa el mensaje por defecto cuando crear falla sin un Error', async () => {
    const built = build({ createDraft: vi.fn(() => Promise.reject('nope')) });
    built.component.newGoldenSetName.set('Algo');
    await built.component.createNew();

    expect(built.component.error()).toBe('No se pudo crear el Golden Set.');
  });
});

describe('RubricPackGoldenSetStepComponent · modo completar casos', () => {
  it('lista los casos, marca los incompletos y abre el diálogo al editar', async () => {
    const built = build();
    await init(built);
    built.component.workingVersionId.set('draft-1');
    built.selectedDetail.set(
      detail('draft-1', [
        caseDetail('c1', { foco: 70, rigor: 80 }, 0),
        caseDetail('c2', { foco: 70 }, 1)
      ])
    );
    built.component.mode.set('complete-cases');
    built.fixture.detectChanges();

    expect(built.element.textContent).toContain('completo');
    expect(built.element.textContent).toContain('faltan puntajes');

    buttonWithText(built.element, 'Editar').click();
    built.fixture.detectChanges();
    expect(built.component.editingCase()?.id).toBe('c1');
    expect(built.component.showCaseDialog()).toBe(true);

    buttonWithText(built.element, 'Completar puntajes').click();
    built.fixture.detectChanges();
    expect(built.component.editingCase()?.id).toBe('c2');
  });

  it('vuelve a seleccionar y agrega casos nuevos', async () => {
    const built = build();
    await init(built);
    built.component.mode.set('complete-cases');
    built.component.workingVersionId.set('draft-1');
    built.fixture.detectChanges();

    buttonWithText(built.element, 'Volver a elegir otro').click();
    built.fixture.detectChanges();
    expect(built.component.mode()).toBe('select');

    built.component.mode.set('complete-cases');
    built.component.workingVersionId.set('draft-1');
    built.fixture.detectChanges();
    buttonWithText(built.element, 'Agregar caso').click();
    built.fixture.detectChanges();
    expect(built.component.showCaseDialog()).toBe(true);
  });

  it('publica cuando el borrador tiene entre 3 y 5 casos completos', async () => {
    const built = build();
    await init(built);
    built.component.workingVersionId.set('draft-1');
    built.selectedDetail.set(
      detail('draft-1', [
        caseDetail('c1', { foco: 70, rigor: 80 }, 0),
        caseDetail('c2', { foco: 70, rigor: 80 }, 1),
        caseDetail('c3', { foco: 70, rigor: 80 }, 2)
      ])
    );
    built.component.mode.set('complete-cases');
    built.fixture.detectChanges();

    expect(built.component.workingCanPublish()).toBe(true);
    buttonWithText(built.element, 'Publicar este Golden Set').click();
    await built.fixture.whenStable();
    expect(built.store.publish).toHaveBeenCalledWith('draft-1');
    expect(built.ready).toHaveBeenCalledWith({ goldenSetVersionId: 'draft-1' });
  });

  it('no publica sin versión de trabajo y guarda o actualiza el caso desde el diálogo', async () => {
    const built = build();
    await init(built);
    await built.component.publishWorking();
    expect(built.store.publish).not.toHaveBeenCalled();

    await built.component.onSaveCase({ caseId: null, input });
    expect(built.store.addCase).not.toHaveBeenCalled();

    built.component.workingVersionId.set('draft-1');
    built.component.mode.set('complete-cases');
    built.component.showCaseDialog.set(true);
    built.fixture.detectChanges();

    const dialog = built.fixture.debugElement.query(By.directive(CaseFormDialogComponent)).componentInstance as CaseFormDialogComponent;
    dialog.save.emit({ caseId: null, input });
    await built.fixture.whenStable();
    expect(built.store.addCase).toHaveBeenCalledWith('draft-1', input);
    expect(built.component.showCaseDialog()).toBe(false);

    built.component.showCaseDialog.set(true);
    built.fixture.detectChanges();
    const dialog2 = built.fixture.debugElement.query(By.directive(CaseFormDialogComponent)).componentInstance as CaseFormDialogComponent;
    dialog2.save.emit({ caseId: 'c9', input });
    await built.fixture.whenStable();
    expect(built.store.updateCase).toHaveBeenCalledWith('draft-1', 'c9', input);

    built.component.showCaseDialog.set(true);
    built.fixture.detectChanges();
    const dialog3 = built.fixture.debugElement.query(By.directive(CaseFormDialogComponent)).componentInstance as CaseFormDialogComponent;
    dialog3.cancelRequested.emit();
    built.fixture.detectChanges();
    expect(built.component.showCaseDialog()).toBe(false);
  });
});
