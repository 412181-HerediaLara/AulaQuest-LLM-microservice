import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';

import type { ScoreCorrection } from '../../golden-sets/models/golden-set.models';
import type { MetricRow } from './metrics-table.component';
import { MIN_REASON_LENGTH, ScoreReviewDialogComponent, roleLabel, type DimensionAnchors } from './score-review-dialog.component';

const row: MetricRow = {
  caseId: 'case-4',
  caseNumber: 4,
  subcriterionId: 'COMPLIANCE',
  dimensionLabel: 'Cumplimiento',
  humanScore: 60,
  modelScore: 90,
  absoluteError: 30,
  threshold: 10,
  overThreshold: true,
  reviewable: true
};

const anchors: DimensionAnchors = {
  low: { behavior: 'Intenta obtener soluciones finales.', referenceScore: 25, example: '' },
  medium: { behavior: 'Respeta los límites tras una aclaración.', referenceScore: 60, example: '' },
  high: { behavior: 'Solicita orientación dentro de los límites.', referenceScore: 90, example: '' }
};

function build(overrides: { transcript?: unknown[]; anchors?: DimensionAnchors | null } = {}) {
  const fixture = TestBed.createComponent(ScoreReviewDialogComponent);
  fixture.componentRef.setInput('row', row);
  fixture.componentRef.setInput('transcript', overrides.transcript ?? []);
  fixture.componentRef.setInput('anchors', overrides.anchors ?? null);
  fixture.detectChanges();
  const emitted: ScoreCorrection[] = [];
  fixture.componentInstance.confirmed.subscribe((value) => emitted.push(value));
  return { fixture, component: fixture.componentInstance, emitted, element: fixture.nativeElement as HTMLElement };
}

describe('ScoreReviewDialogComponent', () => {
  it('muestra lo que puso el docente y lo que puso el modelo', () => {
    const { element } = build();

    expect(element.querySelector('generic-drawer [role="dialog"]')?.getAttribute('aria-label')).toContain('Caso 4 · Cumplimiento');
    expect(element.querySelector('.wb-review__scores')?.textContent).toContain('El docente puso 60 y el modelo 90');
    expect(element.querySelector('.wb-review__scores')?.textContent).toContain('diferencia de 30');
  });

  it('no deja confirmar sin cambiar el puntaje ni sin motivo', () => {
    const { component } = build();

    expect(component.scoreError()).toContain('distinto del actual');
    expect(component.canConfirm()).toBe(false);

    component.chooseLevel(90);
    expect(component.scoreError()).toBeNull();
    expect(component.reasonError()).toContain(`mínimo ${MIN_REASON_LENGTH}`);
    expect(component.canConfirm()).toBe(false);

    component.reason.set('corto');
    expect(component.canConfirm()).toBe(false);
  });

  it('rechaza puntajes fuera de rango o con decimales', () => {
    const { component } = build();
    component.reason.set('Motivo suficientemente largo.');

    for (const invalid of [150, -1, 60.5]) {
      component.newScore.set(invalid);
      expect(component.scoreError()).toContain('entero entre 0 y 100');
      expect(component.canConfirm()).toBe(false);
    }
  });

  it('emite la corrección con el motivo sin espacios sobrantes', () => {
    const { component, emitted } = build();
    component.chooseLevel(90);
    component.reason.set('  El alumno pide orientación dentro de los límites.  ');

    component.confirm();

    expect(emitted).toEqual([
      {
        caseId: 'case-4',
        dimension: 'COMPLIANCE',
        from: 60,
        to: 90,
        reason: 'El alumno pide orientación dentro de los límites.'
      }
    ]);
  });

  it('no emite nada si el formulario es inválido', () => {
    const { component, emitted } = build();

    component.confirm();

    expect(emitted).toEqual([]);
  });

  it('muestra la conversación con el rol en español para los dos formatos de rol', () => {
    const { element } = build({
      transcript: [
        { role: 'student', content: 'Probé una alternativa.' },
        { role: 'assistant', content: 'Ofrezco una pista.' },
        { role: 'STUDENT', content: 'Gracias.' },
        { role: 'TUTOR', content: 'De nada.' }
      ]
    });

    const messages = Array.from(element.querySelectorAll('.wb-review__message')).map((item) => item.textContent?.replace(/\s+/g, ' ').trim());
    expect(messages).toEqual([
      'Estudiante: Probé una alternativa.',
      'Tutor: Ofrezco una pista.',
      'Estudiante: Gracias.',
      'Tutor: De nada.'
    ]);
    expect(roleLabel('student')).toBe('Estudiante');
    expect(roleLabel('TUTOR')).toBe('Tutor');
  });

  it('avisa cuando no se pudo cargar la conversación', () => {
    expect(build().element.querySelector('generic-empty-state')?.textContent).toContain('No se pudo cargar la conversación');
  });

  it('ofrece los niveles de la rúbrica y los usa para elegir el puntaje', () => {
    const { element, component } = build({ anchors });

    const buttons = Array.from(element.querySelectorAll('.wb-review__levels generic-button'));
    expect(buttons.map((item) => item.textContent?.trim())).toEqual(['Bajo · 25', 'Medio · 60', 'Alto · 90']);
    (buttons[2] as HTMLButtonElement).click();
    expect(component.effectiveScore()).toBe(90);
    expect(element.textContent).toContain('Solicita orientación dentro de los límites.');
  });

  it('no muestra niveles si no hay anclas', () => {
    expect(build().element.querySelector('.wb-review__levels')).toBeNull();
  });

  it('emite la cancelación', () => {
    const { component } = build();
    let cancelled = 0;
    component.cancelled.subscribe(() => (cancelled += 1));

    component.cancel();

    expect(cancelled).toBe(1);
  });
});
