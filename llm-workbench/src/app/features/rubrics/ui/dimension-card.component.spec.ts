import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { RubricDimension } from '../models/rubric.models';
import { DimensionCardComponent } from './dimension-card.component';

const dimension = (overrides: Partial<RubricDimension> = {}): RubricDimension => ({
  key: 'dim-1',
  label: 'Autonomía',
  criterion: 'El alumno construye su propio razonamiento',
  weight: 30,
  anchors: {
    low: { referenceScore: 20, behavior: 'Bajo', example: 'Pide solución' },
    medium: { referenceScore: 60, behavior: 'Medio', example: 'Pide pista' },
    high: { referenceScore: 100, behavior: 'Alto', example: 'Resuelve solo' }
  },
  ...overrides
});

describe('DimensionCardComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('ignores an empty weight instead of converting it to zero', () => {
    TestBed.configureTestingModule({ imports: [DimensionCardComponent] });
    const fixture = TestBed.createComponent(DimensionCardComponent);
    fixture.componentRef.setInput('dimension', {
      key: 'd1', label: 'Dimensión', criterion: 'Criterio', weight: 30,
      anchors: {
        low: { referenceScore: 0, behavior: 'Bajo', example: '' },
        medium: { referenceScore: 50, behavior: 'Medio', example: '' },
        high: { referenceScore: 100, behavior: 'Alto', example: '' }
      }
    });
    const changed = vi.fn();
    fixture.componentInstance.weightChange.subscribe(changed);

    fixture.componentInstance.onWeightChange('');
    fixture.componentInstance.onWeightChange('25');

    expect(changed).toHaveBeenCalledTimes(1);
    expect(changed).toHaveBeenCalledWith(25);
    fixture.destroy();
  });

  it('renderiza criterio, anclas y habilita el input solo cuando es editable', () => {
    TestBed.configureTestingModule({ imports: [DimensionCardComponent] });
    const fixture = TestBed.createComponent(DimensionCardComponent);
    fixture.componentRef.setInput('dimension', dimension());
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector('h4')?.textContent).toContain('Autonomía');
    expect(element.querySelector('.criterion-text')?.textContent).toContain('construye su propio razonamiento');
    expect(Array.from(element.querySelectorAll('.anchors-grid .anchor-col')).map((col) => col.textContent))
      .toHaveLength(3);
    expect(element.querySelector('generic-input')).not.toBeNull();

    const changed = vi.fn();
    fixture.componentInstance.weightChange.subscribe(changed);
    const nativeInput = element.querySelector('generic-input input') as HTMLInputElement;
    nativeInput.value = '45';
    nativeInput.dispatchEvent(new Event('input'));
    expect(changed).toHaveBeenCalledWith(45);

    fixture.componentRef.setInput('readOnly', true);
    fixture.detectChanges();
    expect(element.querySelector('generic-input')).toBeNull();
  });

  it('no emite pesos no numéricos', () => {
    TestBed.configureTestingModule({ imports: [DimensionCardComponent] });
    const fixture = TestBed.createComponent(DimensionCardComponent);
    fixture.componentRef.setInput('dimension', dimension());
    const changed = vi.fn();
    fixture.componentInstance.weightChange.subscribe(changed);

    fixture.componentInstance.onWeightChange('abc');

    expect(changed).not.toHaveBeenCalled();
  });
});
