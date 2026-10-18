import { describe, expect, it } from 'vitest';

import { RUN_STATE_FILTERS, RUN_STATE_FILTER_LABELS } from './calibration-runs-list.component';

describe('filtros del historial de corridas', () => {
  it('muestran texto en español coherente con las insignias, sin códigos internos', () => {
    const labels = RUN_STATE_FILTERS.map((option) => RUN_STATE_FILTER_LABELS[option]);

    expect(labels).toEqual(['Todas', 'En cola', 'En ejecución', 'Aprobadas', 'No aprobadas']);
    for (const label of labels) {
      expect(label).not.toMatch(/^[A-Z]+$/);
    }
  });
});
