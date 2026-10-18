import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { RubricStore } from '../data-access/rubric.store';
import type { RubricDimension, RubricVersion } from '../models/rubric.models';
import { RubricEditorComponent } from './rubric-editor.component';

const dimensions: readonly RubricDimension[] = [
  {
    key: 'autonomy',
    label: 'Autonomía',
    criterion: 'Construye su razonamiento',
    weight: 60,
    anchors: {
      low: { referenceScore: 20, behavior: 'Bajo', example: 'a' },
      medium: { referenceScore: 60, behavior: 'Medio', example: 'b' },
      high: { referenceScore: 100, behavior: 'Alto', example: 'c' }
    }
  },
  {
    key: 'clarity',
    label: 'Claridad',
    criterion: 'Explica con claridad',
    weight: 40,
    anchors: {
      low: { referenceScore: 20, behavior: 'Bajo', example: 'a' },
      medium: { referenceScore: 60, behavior: 'Medio', example: 'b' },
      high: { referenceScore: 100, behavior: 'Alto', example: 'c' }
    }
  }
];

const rubric = (state: RubricVersion['state'], version = 1): RubricVersion => ({
  id: 'rub-1',
  familyId: 'fam-1',
  version,
  revision: 1,
  name: 'Rúbrica de prueba',
  state,
  dimensions
});

const nextVersion = (): RubricVersion => ({ ...rubric('DRAFT', 2), id: 'rub-2' });

function build(selected: RubricVersion | null, weightValid = true) {
  const selectedRubric = signal<RubricVersion | null>(selected);
  const totalWeight = signal(weightValid ? 100 : 70);
  const isWeightValid = signal(weightValid);
  const selectRubric = vi.fn(() => Promise.resolve());
  const updateDimensions = vi.fn((versionId: string, dims: readonly RubricDimension[]) => {
    void versionId;
    void dims;
    return Promise.resolve();
  });
  const publish = vi.fn(() => Promise.resolve());
  const createNextVersion = vi.fn(() => Promise.resolve(nextVersion()));

  TestBed.resetTestingModule();
  TestBed.configureTestingModule({
    imports: [RubricEditorComponent],
    providers: [
      provideRouter([]),
      {
        provide: RubricStore,
        useValue: {
          selectedRubric: selectedRubric.asReadonly(),
          totalWeight: totalWeight.asReadonly(),
          isWeightValid: isWeightValid.asReadonly(),
          selectRubric,
          updateDimensions,
          publish,
          createNextVersion
        }
      }
    ]
  });

  const router = TestBed.inject(Router);
  const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
  const fixture = TestBed.createComponent(RubricEditorComponent);
  fixture.componentRef.setInput('versionId', 'rub-1');
  fixture.detectChanges();
  return {
    selectedRubric,
    totalWeight,
    isWeightValid,
    selectRubric,
    updateDimensions,
    publish,
    createNextVersion,
    navigate,
    fixture,
    component: fixture.componentInstance,
    element: fixture.nativeElement as HTMLElement
  };
}

function buttonByText(host: HTMLElement, text: string): HTMLButtonElement {
  const buttons = Array.from(host.querySelectorAll('generic-button')) as HTMLElement[];
  const button = buttons.find((item) => (item.textContent ?? '').trim() === text);
  if (!button) throw new Error(`No se encontró el botón "${text}"`);
  return button as unknown as HTMLButtonElement;
}

describe('RubricEditorComponent', () => {
  afterEach(() => {
    vi.useRealTimers();
    TestBed.resetTestingModule();
  });

  it('muestra el estado de carga mientras no hay rúbrica seleccionada', () => {
    const { selectRubric, element } = build(null);

    expect(selectRubric).toHaveBeenCalledWith('rub-1');
    expect(element.querySelector('.loading-state')).not.toBeNull();
    expect(element.querySelector('wb-dimension-card')).toBeNull();
  });

  it('renderiza un borrador con pesos válidos y publica', () => {
    const { publish, navigate, fixture, element } = build(rubric('DRAFT'));

    expect(element.querySelector('.editor-header')?.textContent).toContain('Rúbrica de prueba');
    expect(element.querySelector('.weights-summary')?.textContent).toContain('100% / 100%');
    expect(element.querySelector('generic-badge')?.textContent).toContain('DRAFT');
    expect(element.querySelectorAll('wb-dimension-card')).toHaveLength(2);
    expect(element.querySelectorAll('wb-dimension-card generic-input')).toHaveLength(2);

    buttonByText(element, 'Publicar Rúbrica').click();
    expect(publish).toHaveBeenCalledWith('rub-1');

    buttonByText(element, '← Volver a Rúbricas').click();
    expect(navigate).toHaveBeenCalledWith(['/rubrics']);
    fixture.destroy();
  });

  it('bloquea la publicación cuando los pesos no suman 100', () => {
    const { publish, fixture, element } = build(rubric('DRAFT'), false);

    expect(element.querySelector('.weights-summary')?.textContent).toContain('Diferencia');
    const publishButton = buttonByText(element, 'Publicar Rúbrica');
    expect((publishButton.querySelector('button') as HTMLButtonElement).disabled).toBe(true);

    fixture.componentInstance.onPublish();
    expect(publish).not.toHaveBeenCalled();
  });

  it('crea una nueva versión desde una rúbrica publicada y navega', async () => {
    const { createNextVersion, navigate, fixture, element } = build(rubric('PUBLISHED', 3));

    expect(element.querySelectorAll('wb-dimension-card generic-input')).toHaveLength(0);
    buttonByText(element, '+ Crear Nueva Versión (Borrador)').click();
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(createNextVersion).toHaveBeenCalledWith('rub-1');
    expect(navigate).toHaveBeenCalledWith(['/rubrics', 'rub-2']);
    fixture.destroy();
  });

  it('debouncea los cambios de peso y guarda las dimensiones actualizadas', () => {
    vi.useFakeTimers();
    const { updateDimensions, fixture, element } = build(rubric('DRAFT'));

    const firstInput = element.querySelector('wb-dimension-card generic-input input') as HTMLInputElement;
    firstInput.value = '55';
    firstInput.dispatchEvent(new Event('input'));

    expect(updateDimensions).not.toHaveBeenCalled();
    vi.advanceTimersByTime(300);

    expect(updateDimensions).toHaveBeenCalledTimes(1);
    expect(updateDimensions.mock.calls[0][0]).toBe('rub-1');
    expect(updateDimensions.mock.calls[0][1][0].weight).toBe(55);

    firstInput.value = '65';
    firstInput.dispatchEvent(new Event('input'));
    fixture.destroy();
    vi.advanceTimersByTime(300);
    expect(updateDimensions).toHaveBeenCalledTimes(1);
  });

  it('descarta los cambios pendientes si la rúbrica ya no es borrador', () => {
    vi.useFakeTimers();
    const { updateDimensions, component, fixture } = build(rubric('PUBLISHED', 3));

    component.onWeightChange(0, 55);
    component.onWeightChange(0, 60);
    vi.advanceTimersByTime(300);

    expect(updateDimensions).not.toHaveBeenCalled();
    fixture.destroy();
  });

  it('ignora los cambios de peso si no hay rúbrica seleccionada', () => {
    vi.useFakeTimers();
    const { updateDimensions, component } = build(null);

    component.onWeightChange(0, 55);
    vi.advanceTimersByTime(300);

    expect(updateDimensions).not.toHaveBeenCalled();
  });
});
