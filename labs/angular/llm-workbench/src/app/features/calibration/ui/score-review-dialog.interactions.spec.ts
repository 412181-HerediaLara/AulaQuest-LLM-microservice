import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { GenericDrawer, GenericInput, GenericTextarea } from '@2026-p4-fe/ui';
import { describe, expect, it, vi } from 'vitest';

import type { ChatMessage } from '../../golden-sets/models/golden-set.models';
import type { MetricRow } from './metrics-table.component';
import { ScoreReviewDialogComponent, roleLabel, type DimensionAnchors } from './score-review-dialog.component';

const row: MetricRow = {
  caseId: 'case-4',
  caseNumber: 4,
  subcriterionId: 'PROGRESSION',
  dimensionLabel: 'Progresión',
  humanScore: 90,
  modelScore: 40,
  absoluteError: 50,
  threshold: 10,
  overThreshold: true,
  reviewable: true
};

const anchors = {
  low: { referenceScore: 30, behavior: 'No progresa.' },
  medium: { referenceScore: 60, behavior: 'Progresa con ayuda.' },
  high: { referenceScore: 90, behavior: 'Progresa solo.' }
} as unknown as DimensionAnchors;

function build(options: {
  transcript?: readonly ChatMessage[];
  anchors?: DimensionAnchors | null;
  row?: MetricRow;
} = {}) {
  const fixture = TestBed.createComponent(ScoreReviewDialogComponent);
  fixture.componentRef.setInput('row', options.row ?? row);
  fixture.componentRef.setInput('transcript', options.transcript ?? []);
  fixture.componentRef.setInput('anchors', options.anchors === undefined ? anchors : options.anchors);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
}

describe('roleLabel', () => {
  it('distingue estudiante de tutor sin importar el formato', () => {
    expect(roleLabel('student')).toBe('Estudiante');
    expect(roleLabel('STUDENT')).toBe('Estudiante');
    expect(roleLabel('tutor')).toBe('Tutor');
  });
});

describe('ScoreReviewDialogComponent', () => {
  it('muestra el caso y los dos puntajes', () => {
    const { fixture, element } = build();
    const drawer = fixture.debugElement.query(By.directive(GenericDrawer)).componentInstance as GenericDrawer;

    expect(drawer.title()).toContain('Revisar Caso 4 · Progresión');
    expect(element.querySelector('.wb-review__scores')?.textContent).toContain('diferencia de 50');
  });

  it('lista la conversación con el rol legible', () => {
    const { element } = build({ transcript: [{ role: 'STUDENT', content: 'Probé una alternativa.' }] });

    expect(element.querySelector('.wb-review__message')?.textContent).toContain('Estudiante:');
    expect(element.textContent).toContain('Probé una alternativa.');
  });

  it('usa el estado vacío cuando no hay conversación', () => {
    const { element } = build({ transcript: [] });

    expect(element.querySelector('generic-empty-state')?.textContent).toContain('No se pudo cargar la conversación');
  });

  it('lista los niveles de la rúbrica y elige un puntaje al pulsarlos', () => {
    const { fixture, component, element } = build();
    const buttons = element.querySelectorAll('.wb-review__levels button');
    expect(buttons).toHaveLength(3);

    (buttons[2] as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(component.newScore()).toBe(90);
  });

  it('no lista niveles sin anclas', () => {
    const { element } = build({ anchors: null });

    expect(element.querySelector('.wb-review__levels')).toBeNull();
  });

  it('valida el puntaje y el motivo antes de confirmar', () => {
    const { component } = build();

    component.newScore.set(150);
    expect(component.scoreError()).toContain('entero entre 0 y 100');
    component.newScore.set(90);
    expect(component.scoreError()).toContain('distinto del actual');
    component.newScore.set(80);
    expect(component.scoreError()).toBeNull();
    expect(component.reasonError()).toContain('mínimo 10 caracteres');

    component.reason.set('El alumno resolvió sin ayuda.');
    expect(component.canConfirm()).toBe(true);
  });

  it('no confirma si la validación falla', () => {
    const { component } = build();
    const confirmed = vi.fn();
    component.confirmed.subscribe(confirmed);

    component.confirm();

    expect(confirmed).not.toHaveBeenCalled();
  });

  it('emite la corrección confirmada con el motivo recortado', () => {
    const { component } = build();
    const confirmed = vi.fn();
    component.confirmed.subscribe(confirmed);

    component.chooseLevel(80);
    component.reason.set('  El alumno resolvió sin ayuda.  ');
    component.confirm();

    expect(confirmed).toHaveBeenCalledWith({
      caseId: 'case-4',
      dimension: 'PROGRESSION',
      from: 90,
      to: 80,
      reason: 'El alumno resolvió sin ayuda.'
    });
  });

  it('emite la cancelación', () => {
    const { component } = build();
    const cancelled = vi.fn();
    component.cancelled.subscribe(cancelled);

    component.cancel();

    expect(cancelled).toHaveBeenCalledOnce();
  });

  it('actualiza el puntaje desde el campo numérico', () => {
    const { fixture, component } = build();
    const input = fixture.debugElement.query(By.directive(GenericInput)).componentInstance as GenericInput;

    input.value.set('75');
    fixture.detectChanges();

    expect(component.newScore()).toBe(75);
    input.value.set('');
    fixture.detectChanges();
    expect(component.newScore()).toBeNull();
  });

  it('actualiza el motivo desde el área de texto', () => {
    const { fixture, component } = build();
    const textarea = fixture.debugElement.query(By.directive(GenericTextarea)).componentInstance as GenericTextarea;

    textarea.value.set('Cambio justificado');
    fixture.detectChanges();

    expect(component.reason()).toBe('Cambio justificado');
  });

  it('confirma desde el submit del formulario', () => {
    const { fixture, component, element } = build();
    const confirmed = vi.fn();
    component.confirmed.subscribe(confirmed);
    component.chooseLevel(80);
    component.reason.set('El alumno resolvió sin ayuda.');
    fixture.detectChanges();

    element.querySelector('form')?.dispatchEvent(new Event('submit'));

    expect(confirmed).toHaveBeenCalledOnce();
  });

  it('cancela al cerrar el drawer', () => {
    const { fixture, component } = build();
    const cancelled = vi.fn();
    component.cancelled.subscribe(cancelled);
    const drawer = fixture.debugElement.query(By.directive(GenericDrawer)).componentInstance as GenericDrawer;

    drawer.close();

    expect(cancelled).toHaveBeenCalledOnce();
  });
});
