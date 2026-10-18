import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it } from 'vitest';

import { StatusBadgeComponent } from './status-badge.component';

function render(state: string | null): { fixture: ReturnType<typeof TestBed.createComponent<StatusBadgeComponent>>; element: HTMLElement } {
  const fixture = TestBed.createComponent(StatusBadgeComponent);
  fixture.componentRef.setInput('state', state);
  fixture.detectChanges();
  return { fixture, element: fixture.nativeElement as HTMLElement };
}

describe('StatusBadgeComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it.each([
    ['QUEUED', 'En cola', 'info'],
    ['RUNNING', 'En ejecución', 'running'],
    ['PASSED', 'Aprobada', 'success'],
    ['FAILED', 'Fallida', 'danger'],
    ['CANCELLED', 'Cancelada', 'neutral'],
    ['NOT_APPROVED', 'No aprobada', 'warning']
  ])('traduce %s a etiqueta y tono propios', (state, label, tone) => {
    const { fixture, element } = render(state);
    expect(fixture.componentInstance.label()).toBe(label);
    expect(fixture.componentInstance.tone()).toBe(tone);
    expect(element.textContent).toContain(label);
    expect(element.querySelector('[data-state]')?.getAttribute('data-state')).toBe(state);
  });

  it('cae a Desconocido con estado nulo o vacío y tono neutro', () => {
    for (const state of [null, '']) {
      const { fixture } = render(state);
      expect(fixture.componentInstance.label()).toBe('Desconocido');
      expect(fixture.componentInstance.tone()).toBe('neutral');
      expect(fixture.componentInstance.kitTone()).toBe('neutral');
    }
  });

  it('muestra el estado crudo cuando es desconocido', () => {
    const { fixture, element } = render('SUPERSEDED');
    expect(fixture.componentInstance.label()).toBe('SUPERSEDED');
    expect(fixture.componentInstance.tone()).toBe('neutral');
    expect(element.textContent).toContain('SUPERSEDED');
  });

  it('mapea los tonos semánticos a la paleta del kit', () => {
    const expected: Record<string, string> = {
      RUNNING: 'gold',
      NOT_APPROVED: 'gold',
      QUEUED: 'secondary',
      PASSED: 'success',
      FAILED: 'danger'
    };
    for (const [state, kitTone] of Object.entries(expected)) {
      const { fixture } = render(state);
      expect(fixture.componentInstance.kitTone()).toBe(kitTone);
    }
  });
});
