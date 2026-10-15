import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { GoldenSetStore } from '../../golden-sets/data-access/golden-set.store';
import type { CourseGoldenSetView, GoldenSetDetail } from '../../golden-sets/models/golden-set.models';
import { RubricPackApiService } from '../data-access/rubric-pack-api.service';
import type { RubricPack, RubricPackVersion } from '../models/rubric-pack.models';
import { RubricPackEditorComponent } from './rubric-pack-editor.component';
import { RubricPackGoldenSetStepComponent } from './rubric-pack-golden-set-step.component';

function anchor(): { behavior: string; referenceScore: number; example: string } {
  return { behavior: 'Hace algo', referenceScore: 50, example: 'Ejemplo' };
}

function dimension(key: string, weight: number): RubricPack {
  const base = anchor();
  return { key, label: key, criterion: 'Criterio', weight, anchors: { low: base, medium: { ...base }, high: { ...base } } };
}

function pack(overrides: Partial<RubricPackVersion> = {}): RubricPackVersion {
  return {
    id: 'pack-1',
    familyId: 'family-1',
    version: 1,
    name: 'Pack',
    state: 'DRAFT',
    revision: 1,
    dimensions: [dimension('foco', 60), dimension('rigor', 40)],
    ...overrides
  };
}

interface BuildOptions {
  api?: Record<string, unknown>;
}

function build(current: RubricPackVersion = pack(), options: BuildOptions = {}) {
  const api = {
    get: vi.fn(() => of(current)),
    update: vi.fn(() => of(current)),
    publish: vi.fn(() => of({ ...current, state: 'PUBLISHED' as const })),
    nextVersion: vi.fn(() => of({ ...current, id: 'next-1', version: 2 })),
    retire: vi.fn(() => of(void 0)),
    ...options.api
  };
  const store = {
    sets: signal<readonly CourseGoldenSetView[]>([]),
    publishedSets: signal<readonly CourseGoldenSetView[]>([]),
    selectedDetail: signal<GoldenSetDetail | null>(null),
    loadSets: vi.fn(async () => {}),
    loadDetailsBatch: vi.fn(async () => [] as readonly GoldenSetDetail[]),
    selectSet: vi.fn(async () => {}),
    createDraft: vi.fn(async () => ({ id: 'gs-new', familyId: 'f', name: 'N', version: 1, state: 'DRAFT' as const, cases: [] })),
    addCase: vi.fn(async () => {}),
    updateCase: vi.fn(async () => {}),
    publish: vi.fn(async () => {})
  };
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      { provide: WorkbenchContextStore, useValue: { courseId: () => 'course-1' } },
      { provide: RubricPackApiService, useValue: api },
      { provide: GoldenSetStore, useValue: store }
    ]
  });
  const fixture = TestBed.createComponent(RubricPackEditorComponent);
  fixture.componentRef.setInput('versionId', 'pack-1');
  const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, api, store, navigate };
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
  const control = host.querySelector('input,textarea') as HTMLInputElement | HTMLTextAreaElement | null;
  if (!control) {
    throw new Error('El control no tiene input/textarea');
  }
  control.value = value;
  control.dispatchEvent(new Event('input'));
}

function goldenSetStep(fixture: Built['fixture']): RubricPackGoldenSetStepComponent {
  const debug = fixture.debugElement.query(By.directive(RubricPackGoldenSetStepComponent));
  if (!debug) {
    throw new Error('El paso de Golden Set no está renderizado');
  }
  return debug.componentInstance;
}

describe('RubricPackEditorComponent · render del paso de dimensiones', () => {
  it('muestra las dimensiones y sus anclas, sin alertas cuando el paso está completo', async () => {
    const built = build();
    await init(built);

    expect(built.element.querySelectorAll('.dimension-editor')).toHaveLength(2);
    expect(built.element.querySelectorAll('.dimension-editor__anchors fieldset')).toHaveLength(6);
    expect(built.element.textContent).not.toContain('Las claves de dimensión deben ser únicas');
    expect(built.element.textContent).not.toContain('Los pesos deben sumar 100');
    expect(buttonWithText(built.element, 'Guardar borrador')).not.toBeNull();

    buttonWithText(built.element, 'Siguiente').click();
    built.fixture.detectChanges();
    expect(built.component.step()).toBe(2);
  });

  it('actualiza los puntajes de referencia de las anclas', async () => {
    const built = build();
    await init(built);

    const scoreInputs = Array.from(built.element.querySelectorAll('.dimension-editor__anchors generic-input')).filter(
      (node) => (node.textContent ?? '').includes('Puntaje')
    );
    expect(scoreInputs).toHaveLength(6);
    for (const input of scoreInputs) {
      typeInto(input, '75');
    }
    built.fixture.detectChanges();

    expect(built.component.pack()?.dimensions[0]?.anchors.low.referenceScore).toBe(75);
  });

  it('advierte claves duplicadas y pesos que no suman 100', async () => {
    const built = build(pack({ dimensions: [dimension('foco', 60), dimension('foco', 30)] }));
    await init(built);

    expect(built.element.textContent).toContain('Las claves de dimensión deben ser únicas');
    expect(built.element.textContent).toContain('Los pesos deben sumar 100');
    expect(built.component.dimensionsReady()).toBe(false);
  });

  it('cubre los manejadores de edición de dimensiones y anclas y guarda', async () => {
    const built = build();
    await init(built);

    const nameInput = built.element.querySelector('generic-card generic-input') as Element;
    typeInto(nameInput, 'Pack editado');

    for (const input of Array.from(built.element.querySelectorAll('.dimension-editor generic-input'))) {
      const isNumeric = (input.textContent ?? '').includes('Peso') || (input.textContent ?? '').includes('Puntaje');
      typeInto(input, isNumeric ? '50' : 'Valor');
    }
    const textarea = built.element.querySelector('.dimension-editor generic-textarea') as Element;
    typeInto(textarea, 'Criterio nuevo');
    built.fixture.detectChanges();

    expect(built.component.pack()?.name).toBe('Pack editado');
    expect(built.component.pack()?.dimensions[0]?.label).toBe('Valor');

    buttonWithText(built.element, 'Quitar').click();
    built.fixture.detectChanges();
    expect(built.component.pack()?.dimensions).toHaveLength(1);

    buttonWithText(built.element, '＋ Agregar dimensión').click();
    built.fixture.detectChanges();
    expect(built.component.pack()?.dimensions).toHaveLength(2);

    buttonWithText(built.element, 'Guardar borrador').click();
    await built.fixture.whenStable();
    expect(built.api.update).toHaveBeenCalled();
  });

  it('muestra el error de guardado cuando la persistencia falla', async () => {
    const failing = build(pack(), { api: { update: vi.fn(() => throwError(() => new Error('boom'))) } });
    await init(failing);
    buttonWithText(failing.element, 'Guardar borrador').click();
    await failing.fixture.whenStable();
    await failing.fixture.whenStable();
    failing.fixture.detectChanges();
    expect(failing.element.querySelector('generic-callout')?.textContent).toContain('No se pudo guardar');
  });

  it('un pack publicado no ofrece guardar ni agregar dimensiones', async () => {
    const published = build(pack({ state: 'PUBLISHED' }));
    await init(published);
    expect(published.component.dimensionsReady()).toBe(true);
    const saveButtons = Array.from(published.element.querySelectorAll('generic-button')).filter((node) =>
      (node.textContent ?? '').includes('Guardar borrador')
    );
    expect(saveButtons).toHaveLength(0);
    expect(published.element.querySelectorAll('.dimension-editor')).toHaveLength(2);
  });
});

describe('RubricPackEditorComponent · navegación y resumen', () => {
  it('navega con el stepper, el footer y el evento de Golden Set listo', async () => {
    const built = build();
    await init(built);

    const steps = built.element.querySelectorAll('generic-stepper .tpi-step-btn');
    (steps[1] as HTMLElement).click();
    built.fixture.detectChanges();
    expect(built.component.step()).toBe(2);

    goldenSetStep(built.fixture).ready.emit({ goldenSetVersionId: 'gs-1' });
    built.fixture.detectChanges();
    expect(built.component.step()).toBe(3);
    expect(built.element.textContent).toContain('Golden Set elegido: gs-1');

    buttonWithText(built.element, 'Publicar').click();
    await built.fixture.whenStable();
    await built.fixture.whenStable();
    built.fixture.detectChanges();
    expect(built.api.update).toHaveBeenCalled();
    expect(built.api.publish).toHaveBeenCalledWith('course-1', 'pack-1', 'gs-1');
    expect(built.element.textContent).toContain('Pack publicado.');

    buttonWithText(built.element, 'Atrás').click();
    built.fixture.detectChanges();
    expect(built.component.step()).toBe(2);
  });

  it('en un pack publicado ofrece una nueva versión y la navega', async () => {
    const built = build(pack({ state: 'PUBLISHED' }));
    await init(built);

    built.component.step.set(3);
    built.component.selectedGoldenSetId.set('gs-1');
    built.fixture.detectChanges();

    expect(built.element.textContent).toContain('Pack publicado.');
    buttonWithText(built.element, 'Nueva versión').click();
    await built.fixture.whenStable();
    expect(built.api.nextVersion).toHaveBeenCalledWith('course-1', 'pack-1');
    expect(built.navigate).toHaveBeenCalledWith(['/rubric-packs', 'next-1']);
  });

  it('permite retirar un borrador y navega a la lista', async () => {
    const built = build();
    await init(built);
    built.component.step.set(3);
    built.component.selectedGoldenSetId.set('gs-1');
    built.fixture.detectChanges();

    expect(buttonWithText(built.element, 'Publicar')).not.toBeNull();
    buttonWithText(built.element, 'Retirar').click();
    await built.fixture.whenStable();
    expect(built.api.retire).toHaveBeenCalledWith('course-1', 'pack-1');
    expect(built.navigate).toHaveBeenCalledWith(['/rubric-packs']);
  });

  it('informa el fallo al publicar', async () => {
    const built = build(pack(), { api: { publish: vi.fn(() => throwError(() => new Error('boom'))) } });
    await init(built);
    await built.component.publish();

    expect(built.api.publish).not.toHaveBeenCalled();
    expect(built.component.error()).toBeNull();

    built.component.selectedGoldenSetId.set('gs-1');
    await built.component.publish();

    expect(built.component.error()).toContain('No se pudo publicar');
  });

  it('no avanza ni salta de paso cuando el paso actual está incompleto', async () => {
    const built = build(pack({ dimensions: [dimension('foco', 60)] }));
    await init(built);

    built.component.next();
    expect(built.component.step()).toBe(1);

    expect(built.component.canGoTo(0)).toBe(false);
    expect(built.component.canGoTo(4)).toBe(false);
    expect(built.component.isStepComplete(0)).toBe(false);
    expect(built.component.isStepComplete(4)).toBe(false);
  });
});

describe('RubricPackEditorComponent · ramas defensivas', () => {
  it('tolera un pack todavía sin cargar', async () => {
    const built = build();

    expect(built.component.dimensionKeys()).toEqual([]);
    expect(built.component.totalWeight()).toBe(0);
    expect(built.component.duplicateKeys()).toBe(false);
    expect(built.component.dimensionsReady()).toBe(false);
    expect(await built.component.save()).toBe(false);

    await built.component.nextVersion();
    await built.component.retire();
    await built.component.publish();
    expect(built.api.nextVersion).not.toHaveBeenCalled();
    expect(built.api.retire).not.toHaveBeenCalled();
  });

  it('evalúa cada paso del asistente según su estado', async () => {
    const built = build();
    await init(built);

    expect(built.component.isStepComplete(1)).toBe(true);
    expect(built.component.isStepComplete(2)).toBe(false);
    built.component.selectedGoldenSetId.set('gs-1');
    expect(built.component.isStepComplete(2)).toBe(true);
    expect(built.component.isStepComplete(3)).toBe(false);
  });

  it('un pack publicado evalúa el paso 3 y no muta dimensiones', async () => {
    const built = build(pack({ state: 'PUBLISHED' }));
    await init(built);

    expect(built.component.isStepComplete(3)).toBe(true);
    const before = built.component.pack()?.dimensions.length;
    built.component.addDimension();
    built.component.removeDimension(0);
    built.component.updateDimension(0, 'label', 'X');
    built.component.updateAnchor(0, 'low', 'behavior', 'Y');
    expect(built.component.pack()?.dimensions.length).toBe(before);
    built.component.back();
    expect(built.component.step()).toBe(1);
  });

  it('refleja el estado de guardado en curso', async () => {
    const built = build();
    await init(built);

    built.component.saving.set(true);
    built.fixture.detectChanges();
    expect(built.element.textContent).toContain('Guardando…');
  });
});
