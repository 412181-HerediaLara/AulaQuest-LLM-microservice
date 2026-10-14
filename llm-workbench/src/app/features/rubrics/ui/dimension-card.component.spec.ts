import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { DimensionCardComponent } from './dimension-card.component';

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
});
