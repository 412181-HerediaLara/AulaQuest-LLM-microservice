import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { GoldenSetApiService } from '../../golden-sets/data-access/golden-set-api.service';
import type { CourseGoldenSetView } from '../../golden-sets/models/golden-set.models';
import { RubricApiService } from '../../rubrics/data-access/rubric-api.service';
import type { RubricSummary, RubricVersion } from '../../rubrics/models/rubric.models';
import { RubricPackApiService } from '../data-access/rubric-pack-api.service';
import type { RubricPack, RubricPackVersion } from '../models/rubric-pack.models';
import { RubricPackListPageComponent } from './rubric-pack-list-page.component';

function dimension(key: string, weight: number): RubricPack {
  const anchor = { behavior: 'Hace algo', referenceScore: 50, example: 'Ejemplo' };
  return {
    key,
    label: key,
    criterion: 'Criterio',
    weight,
    anchors: { low: anchor, medium: { ...anchor }, high: { ...anchor } }
  };
}

function pack(overrides: Partial<RubricPackVersion> = {}): RubricPackVersion {
  return {
    id: 'pack-1',
    familyId: 'family-1',
    version: 1,
    name: 'Pack',
    state: 'DRAFT',
    revision: 1,
    dimensions: [dimension('foco', 100)],
    ...overrides
  };
}

function goldenSet(overrides: Partial<CourseGoldenSetView> = {}): CourseGoldenSetView {
  return {
    id: 'gs-1',
    familyId: 'gs-family-1',
    name: 'Golden',
    version: 1,
    state: 'PUBLISHED',
    cases: [{ id: 'c-1', order: 0, author: 'author-1', reviewState: 'DRAFT' }],
    ...overrides
  };
}

interface BuildOptions {
  packs?: readonly RubricPackVersion[];
  sets?: readonly CourseGoldenSetView[];
  api?: Record<string, unknown>;
  rubrics?: Record<string, unknown>;
  goldenSets?: Record<string, unknown>;
}

function build(options: BuildOptions = {}) {
  const api = {
    list: vi.fn(() => of(options.packs ?? [])),
    create: vi.fn(() => of(pack({ id: 'created-1', name: 'Nuevo pack' }))),
    nextVersion: vi.fn(() => of(pack({ id: 'next-1', name: 'Pack', version: 2 }))),
    retire: vi.fn(() => of(void 0)),
    ...options.api
  };
  const rubrics = {
    listRubrics: vi.fn(() => of<readonly RubricSummary[]>([])),
    getRubricDetail: vi.fn(() => of<RubricVersion>({ ...pack(), dimensions: [] })),
    ...options.rubrics
  };
  const goldenSets = {
    listGoldenSets: vi.fn(() => of(options.sets ?? [])),
    ...options.goldenSets
  };
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      { provide: WorkbenchContextStore, useValue: { mode: () => 'LIVE', courseId: () => 'course-1' } },
      { provide: RubricPackApiService, useValue: api },
      { provide: RubricApiService, useValue: rubrics },
      { provide: GoldenSetApiService, useValue: goldenSets }
    ]
  });
  const fixture = TestBed.createComponent(RubricPackListPageComponent);
  const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
  return { fixture, component: fixture.componentInstance, api, rubrics, goldenSets, navigate };
}

async function settle(fixture: ReturnType<typeof build>['fixture']): Promise<void> {
  for (let cycle = 0; cycle < 6; cycle += 1) {
    fixture.detectChanges();
    await fixture.whenStable();
    await Promise.resolve();
  }
  fixture.detectChanges();
}

async function render(options: BuildOptions = {}) {
  const built = build(options);
  await settle(built.fixture);
  return { ...built, element: built.fixture.nativeElement as HTMLElement };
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

describe('RubricPackListPageComponent · carga y tarjetas', () => {
  it('carga packs y Golden Sets al montar y arma las tarjetas con sus estados', async () => {
    const draftIncomplete = pack({ id: 'p-incomplete', name: 'Sin dimensiones', dimensions: [] });
    const draftReady = pack({ id: 'p-draft', name: 'Listo para publicar' });
    const publishedReady = pack({ id: 'p-published', name: 'Publicado', state: 'PUBLISHED' });
    const draftWithBase = pack({ id: 'p-base', name: 'Con base' });
    const { element, component, api, goldenSets } = await render({
      packs: [draftIncomplete, draftReady, publishedReady, draftWithBase],
      sets: [
        goldenSet({ id: 'gs-draft', preparedForRubricVersionId: 'p-draft', preparedDimensionKeys: ['foco'] }),
        goldenSet({ id: 'gs-published', preparedForRubricVersionId: 'p-published', preparedDimensionKeys: ['foco'] }),
        goldenSet({ id: 'gs-base', state: 'DRAFT', preparedForRubricVersionId: 'p-base' }),
        goldenSet({ id: 'gs-other', preparedForRubricVersionId: 'p-otro', preparedDimensionKeys: ['foco'] })
      ]
    });

    expect(api.list).toHaveBeenCalledWith('course-1');
    expect(goldenSets.listGoldenSets).toHaveBeenCalledWith('course-1');

    const cards = component.cards();
    expect(cards.map((card) => card.goldenSetStatus)).toEqual([
      'SIN ASIGNAR', 'LISTO', 'LISTO', 'EN PREPARACIÓN'
    ]);
    expect(cards[0]?.readiness).toContain('Faltan dimensiones');
    expect(cards[0]?.nextAction).toBe('Completar dimensiones');
    expect(cards[1]?.readiness).toBe('Listo para publicar.');
    expect(cards[1]?.nextAction).toBe('Publicar pack');
    expect(cards[2]?.readiness).toBe('Listo para calibrar.');
    expect(cards[2]?.nextAction).toBe('Ver calibración');
    expect(cards[3]?.readiness).toBe('Golden Set: en preparación.');

    expect(element.querySelectorAll('.pack-card')).toHaveLength(4);
    expect(element.textContent).toContain('1 dimensión configuradas');
    expect(element.textContent).toContain('Publicado');
    expect(element.textContent).toContain('Borrador');
  });

  it('marca INCOMPATIBLE cuando las claves del pack no coinciden con el Golden Set', async () => {
    const incompatible = pack({
      id: 'p-inc',
      dimensions: [dimension('foco', 100)]
    });
    const { component } = await render({
      packs: [incompatible],
      sets: [goldenSet({ preparedForRubricVersionId: 'p-inc', preparedDimensionKeys: ['otra', 'extra'] })]
    });

    expect(component.cards()[0]?.goldenSetStatus).toBe('INCOMPATIBLE');
    expect(component.cards()[0]?.nextAction).toBe('Preparar Golden Set');
  });

  it('muestra el estado vacío cuando no hay packs', async () => {
    const { element } = await render({ packs: [] });

    expect(element.querySelector('generic-empty-state')).not.toBeNull();
    expect(element.querySelectorAll('.pack-card')).toHaveLength(0);
  });

  it('muestra el mensaje de error devuelto por el backend al crear', async () => {
    const { element, component, fixture } = await render();

    component.error.set('No sos docente de este curso.');
    fixture.detectChanges();

    expect(element.querySelector('generic-callout')?.textContent).toContain('No sos docente');
  });
});

describe('RubricPackListPageComponent · creación', () => {
  it('dispara la creación y la copia desde los botones del encabezado', async () => {
    const { element, fixture, api, rubrics } = await render();

    buttonWithText(element.querySelector('.packs-page__actions') as HTMLElement, 'Crear pack').click();
    await settle(fixture);
    expect(api.create).toHaveBeenCalledTimes(1);

    buttonWithText(element.querySelector('.packs-page__actions') as HTMLElement, 'Usar rúbrica publicada').click();
    await settle(fixture);
    expect(rubrics.listRubrics).toHaveBeenCalledWith('course-1');
  });

  it('crea un pack vacío con el siguiente nombre libre y navega a su editor', async () => {
    const { component, api, navigate } = await render({
      packs: [pack({ name: 'Nuevo pack' }), pack({ id: 'p-2', name: 'Nuevo pack 2' })]
    });

    await component.create();

    expect(api.create).toHaveBeenCalledWith('course-1', { name: 'Nuevo pack 3', dimensions: [] });
    expect(navigate).toHaveBeenCalledWith(['/rubric-packs', 'created-1']);
  });

  it('crea a partir de la rúbrica publicada mapeando las claves modulares', async () => {
    const source: RubricSummary = { ...pack(), id: 'rubric-1', name: 'Rúbrica U', state: 'PUBLISHED' };
    const detail: RubricVersion = {
      ...source,
      dimensions: [
        { key: 'AUTONOMY', label: 'Autonomía', criterion: 'C', weight: 60, anchors: anchorTriple() },
        { key: 'desconocida', label: 'Otra', criterion: 'C', weight: 40, anchors: anchorTriple() }
      ]
    };
    const { component, api } = await render({
      rubrics: { listRubrics: vi.fn(() => of<readonly RubricSummary[]>([source])), getRubricDetail: vi.fn(() => of(detail)) }
    });

    await component.createFromInstitutional();

    expect(api.create).toHaveBeenCalledWith('course-1', {
      name: 'Rúbrica U · pack modular',
      dimensions: [
        expect.objectContaining({ key: 'autonomy', weight: 60 }),
        expect.objectContaining({ key: 'desconocida', weight: 40 })
      ]
    });
  });

  it('avisa cuando no hay ninguna rúbrica publicada para usar como base', async () => {
    const { component } = await render();

    await component.createFromInstitutional();

    expect(component.error()).toBe('No se pudo crear el pack. Revisá los datos e intentá nuevamente.');
  });

  it('traduce el ProblemDetail del backend cuando la creación falla con HTTP', async () => {
    const api = { create: vi.fn(() => throwError(() => new HttpErrorResponse({ status: 422, error: { code: 'VALIDATION_ERROR' } }))) };
    const { component } = await render({ api });

    await component.create();

    expect(component.error()).toContain('datos inválidos');
  });

  it('muestra un mensaje genérico ante un error que no es HTTP', async () => {
    const api = { create: vi.fn(() => throwError(() => new Error('boom'))) };
    const { component } = await render({ api });

    await component.create();

    expect(component.error()).toBe('No se pudo crear el pack. Revisá los datos e intentá nuevamente.');
  });
});

describe('RubricPackListPageComponent · acciones de tarjeta', () => {
  it('abre el editor al hacer clic en la tarjeta y en su acción principal', async () => {
    const target = pack({ id: 'p-1', name: 'Pack A' });
    const { element, component, navigate } = await render({ packs: [target] });

    buttonWithText(element.querySelector('.pack-card') as HTMLElement, 'Editar y renombrar').click();
    component.open(target);

    expect(navigate).toHaveBeenCalledWith(['/rubric-packs', 'p-1']);
  });

  it('abre el editor desde el botón de acción principal de la tarjeta', async () => {
    const target = pack({ id: 'p-1', name: 'Pack A', dimensions: [] });
    const { element, navigate } = await render({ packs: [target] });

    buttonWithText(element.querySelector('.pack-card') as HTMLElement, 'Completar dimensiones').click();

    expect(navigate).toHaveBeenCalledWith(['/rubric-packs', 'p-1']);
  });

  it('crea una nueva versión desde el botón de la tarjeta', async () => {
    const target = pack({ id: 'p-1', name: 'Pack A' });
    const { element, fixture, api, navigate } = await render({ packs: [target] });

    buttonWithText(element.querySelector('.pack-card') as HTMLElement, 'Nueva versión').click();
    await settle(fixture);

    expect(api.nextVersion).toHaveBeenCalledWith('course-1', 'p-1');
    expect(navigate).toHaveBeenCalledWith(['/rubric-packs', 'next-1']);
  });

  it('informa el fallo al crear una nueva versión', async () => {
    const target = pack({ id: 'p-1', name: 'Pack A' });
    const api = { nextVersion: vi.fn(() => throwError(() => new Error('boom'))) };
    const { component } = await render({ packs: [target], api });

    await component.createVersion(target, new Event('click'));

    expect(component.error()).toBe('No se pudo crear una nueva versión del pack. Intentá nuevamente.');
  });

  it('retira un borrador y recarga la lista', async () => {
    const target = pack({ id: 'p-1', name: 'Pack A' });
    const { element, fixture, api } = await render({ packs: [target] });

    const retireButton = buttonWithText(element.querySelector('.pack-card') as HTMLElement, 'Retirar');
    expect(retireButton).not.toBeNull();
    retireButton.click();
    await settle(fixture);

    expect(api.retire).toHaveBeenCalledWith('course-1', 'p-1');
    expect(api.list).toHaveBeenCalledTimes(2);
  });

  it('informa el fallo al retirar un pack', async () => {
    const target = pack({ id: 'p-1', name: 'Pack A' });
    const api = { retire: vi.fn(() => throwError(() => new Error('boom'))) };
    const { component } = await render({ packs: [target], api });

    await component.retire(target, new Event('click'));

    expect(component.error()).toBe('No se pudo retirar el pack. Intentá nuevamente.');
  });

  it('no muestra el botón Retirar en packs publicados', async () => {
    const target = pack({ id: 'p-1', name: 'Pack A', state: 'PUBLISHED' });
    const { element } = await render({ packs: [target] });

    const retire = Array.from(element.querySelectorAll('generic-button')).filter((node) =>
      (node.textContent ?? '').includes('Retirar')
    );
    expect(retire).toHaveLength(0);
  });
});

function anchorTriple() {
  const anchor = { behavior: 'Hace algo', referenceScore: 50, example: 'Ejemplo' };
  return { low: anchor, medium: { ...anchor }, high: { ...anchor } };
}
