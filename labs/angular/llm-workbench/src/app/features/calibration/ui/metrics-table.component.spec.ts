import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';

import type { CalibrationMetricsResponse } from '../models/calibration.models';
import {
  MetricsTableComponent,
  buildDimensionChart,
  formatDecimal,
  toDimensionRows
} from './metrics-table.component';

const failingOnIndividualError: CalibrationMetricsResponse = {
  runId: 'run-1',
  maeFinal: 3.9,
  maxIndividualError: 30,
  dimensionErrors: { PROGRESSION: 30, CLARITY: 0 },
  passed: false,
  caseMetrics: [
    { caseId: 'uuid-a', subcriterionId: null, dimension: 'PROGRESSION', humanScore: 90, modelScore: 60, absoluteError: 30, threshold: 10 },
    { caseId: 'uuid-a', subcriterionId: null, dimension: 'CLARITY', humanScore: 90, modelScore: 90, absoluteError: 0, threshold: 10 },
    { caseId: 'uuid-b', subcriterionId: null, dimension: 'PROGRESSION', humanScore: 90, modelScore: 90, absoluteError: 0, threshold: 10 }
  ]
};

function render(metrics: CalibrationMetricsResponse | null): HTMLElement {
  const fixture = TestBed.createComponent(MetricsTableComponent);
  fixture.componentRef.setInput('metrics', metrics);
  fixture.detectChanges();
  return fixture.nativeElement as HTMLElement;
}

describe('MetricsTableComponent', () => {
  it('numera los casos y muestra la dimensión de la rúbrica global', () => {
    const rows = Array.from(render(failingOnIndividualError).querySelectorAll('tbody tr'));

    expect(rows.map((row) => row.children[0]?.textContent?.trim())).toEqual(['Caso 1', 'Caso 1', 'Caso 2']);
    expect(rows[0]?.children[1]?.textContent?.trim()).toBe('Progresión');
    expect(rows[0]?.classList.contains('wb-metrics-table__row--over')).toBe(true);
    expect(rows[1]?.classList.contains('wb-metrics-table__row--over')).toBe(false);
  });

  it('cuando no aprueba, dice qué se puede hacer sin repetir el veredicto', () => {
    const guidance = render(failingOnIndividualError).querySelector('.wb-metrics-table__guidance');

    expect(guidance?.querySelector('h3')?.textContent).toContain('Qué podés hacer');
    expect(guidance?.textContent).toContain('otro modelo');
    expect(guidance?.textContent).toContain('rúbrica');
    expect(guidance?.textContent).toContain('Golden Set');
    expect(guidance?.textContent).not.toContain('supera el máximo');
    expect(guidance?.querySelectorAll('li')).toHaveLength(3);
  });

  it('muestra el desglose completo dentro de una disclosure del kit', () => {
    const details = render(failingOnIndividualError).querySelector('generic-disclosure.wb-metrics-table__details');

    expect(details).not.toBeNull();
    expect(details?.querySelector('table')).not.toBeNull();
    expect(details?.querySelector('figure')).not.toBeNull();
  });

  it('no muestra la guía cuando la corrida aprueba', () => {
    const element = render({ ...failingOnIndividualError, maeFinal: 2, maxIndividualError: 10, passed: true });

    expect(element.querySelector('.wb-metrics-table__guidance')).toBeNull();
  });

  it('muestra el estado vacío sin métricas', () => {
    expect(render(null).textContent).toContain('Sin métricas disponibles');
  });

  it('cae a valores neutros cuando no hay métricas', () => {
    const fixture = TestBed.createComponent(MetricsTableComponent);
    fixture.componentRef.setInput('metrics', null);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    expect(component.hasMetrics()).toBe(false);
    expect(component.maeFinal()).toBeNull();
    expect(component.maxIndividualError()).toBeNull();
    expect(component.rows()).toEqual([]);
    expect(component.backendPassed()).toBe(false);
    expect(component.chart().height).toBe(0);
    expect(toDimensionRows(undefined)).toEqual([]);
    expect(buildDimensionChart([], 0).height).toBe(0);
  });

  it('formatea los decimales con coma y tolera la ausencia de dato', () => {
    expect(formatDecimal(3.94)).toBe('3,9');
    expect(formatDecimal(5)).toBe('5');
    expect(formatDecimal(null)).toBe('—');
  });

  it('no muestra jerga interna al usuario', () => {
    const text = render(failingOnIndividualError).textContent ?? '';
    const empty = render(null).textContent ?? '';

    for (const visible of [text, empty]) {
      expect(visible).not.toContain('PAR-14');
      expect(visible).not.toContain('PASSED');
      expect(visible).not.toContain('backend');
    }
    expect(text).toContain('Resultado: No aprobada');
  });

  it('lista dónde se desvió el modelo, con lo que puso el docente y lo que puso el modelo', () => {
    const element = render(failingOnIndividualError);

    const items = Array.from(element.querySelectorAll('.wb-metrics-table__disagreements li'));
    expect(items).toHaveLength(1);
    expect(items[0]?.textContent).toContain('Caso 1 · Progresión');
    expect(items[0]?.textContent).toContain('el docente puso 90 y el modelo 60');
    expect(items[0]?.textContent).toContain('diferencia de 30');
    expect(element.querySelector('.wb-metrics-table__disagreements')?.textContent).toContain('corregí el Golden Set');
  });

  it('ordena los desvíos de mayor a menor', () => {
    const element = render({
      ...failingOnIndividualError,
      caseMetrics: [
        { caseId: 'a', subcriterionId: null, dimension: 'CLARITY', humanScore: 90, modelScore: 60, absoluteError: 30, threshold: 10 },
        { caseId: 'b', subcriterionId: null, dimension: 'AUTONOMY', humanScore: 25, modelScore: 90, absoluteError: 65, threshold: 10 }
      ]
    });

    const items = Array.from(element.querySelectorAll('.wb-metrics-table__disagreements li'));
    expect(items.map((item) => item.textContent)).toEqual([
      expect.stringContaining('Caso 2 · Autonomía'),
      expect.stringContaining('Caso 1 · Claridad')
    ]);
  });

  it('no muestra el panel de desvíos cuando ninguna celda supera el error tolerado', () => {
    const element = render({
      ...failingOnIndividualError,
      maxIndividualError: 0,
      passed: true,
      caseMetrics: [{ caseId: 'a', subcriterionId: null, dimension: 'CLARITY', humanScore: 90, modelScore: 90, absoluteError: 0, threshold: 10 }]
    });

    expect(element.querySelector('.wb-metrics-table__disagreements')).toBeNull();
  });

  it('ofrece revisar el puntaje del docente solo si está habilitado y la celda tiene dimensión', () => {
    const fixture = TestBed.createComponent(MetricsTableComponent);
    fixture.componentRef.setInput('metrics', {
      ...failingOnIndividualError,
      caseMetrics: [
        ...failingOnIndividualError.caseMetrics,
        { caseId: 'h', subcriterionId: 'sub-uuid', dimension: null, humanScore: 90, modelScore: 40, absoluteError: 50, threshold: 10 }
      ]
    });
    const element = fixture.nativeElement as HTMLElement;
    fixture.detectChanges();
    expect(element.querySelectorAll('.wb-metrics-table__review')).toHaveLength(0);

    fixture.componentRef.setInput('reviewEnabled', true);
    fixture.detectChanges();
    const buttons = element.querySelectorAll('.wb-metrics-table__review');
    expect(buttons).toHaveLength(1);

    const requested: unknown[] = [];
    fixture.componentInstance.reviewRequested.subscribe((value) => requested.push(value));
    (buttons[0] as HTMLButtonElement).click();
    expect(requested).toEqual([expect.objectContaining({ caseNumber: 1, subcriterionId: 'PROGRESSION', humanScore: 90 })]);
  });
});
