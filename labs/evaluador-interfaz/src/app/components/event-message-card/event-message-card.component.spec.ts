import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { ParsedEvent } from '../../models/evaluador.models';
import { EventMessageCardComponent } from './event-message-card.component';

const eventOf = (type: string, payload: Record<string, unknown>): ParsedEvent => {
  const envelope = { eventId: 'e1', eventType: type, eventVersion: 1, timestamp: '2026-10-11T10:00:00Z', producer: 'p', payload };
  return { key: 'a1', offset: 7, timestamp: Date.UTC(2026, 9, 11), headers: { eventType: type }, value: JSON.stringify(envelope), envelope, type };
};

describe('EventMessageCardComponent', () => {
  const render = (event: ParsedEvent) => {
    const fixture = TestBed.createComponent(EventMessageCardComponent);
    fixture.componentRef.setInput('event', event);
    fixture.detectChanges();
    return { component: fixture.componentInstance, el: fixture.nativeElement as HTMLElement };
  };

  it('SCORE_CALCULATED muestra el total y las cinco dimensiones', () => {
    const { component, el } = render(
      eventOf('SCORE_CALCULATED', {
        score: 72,
        dimensions: { autonomy: 80, clarity: 70, progression: 60, compliance: 90, efficiency: 50 },
        evaluator: { provider: 'fake', model: 'fake-evaluator-v1' },
      }),
    );

    expect(component.score()).toBe(72);
    expect(component.tone()).toBe('green');
    expect(component.evaluator()).toBe('fake · fake-evaluator-v1');
    expect(el.querySelectorAll('[role="meter"]').length).toBe(5);
    expect(el.textContent).toContain('Autonomía');
  });

  it('SCORE_DEFERRED muestra el motivo y desde cuándo reintentar', () => {
    const { el, component } = render(eventOf('SCORE_DEFERRED', { reason: 'INVALID_MODEL_RESPONSE', retryFrom: '2026-10-11T10:30:00Z' }));

    expect(component.tone()).toBe('gold');
    expect(el.textContent).toContain('INVALID_MODEL_RESPONSE');
    expect(el.textContent).toContain('2026-10-11T10:30:00Z');
  });

  it('SCORE_NOT_EVALUATED muestra que no hay nota', () => {
    const { el } = render(eventOf('SCORE_NOT_EVALUATED', { reason: 'NO_CHAT' }));

    expect(el.textContent).toContain('sin nota');
    expect(el.textContent).toContain('NO_CHAT');
  });

  it('ATTEMPT_CLOSED muestra el largo de la transcripción', () => {
    const { component } = render(eventOf('ATTEMPT_CLOSED', { transcript: [{}, {}, {}] }));

    expect(component.transcriptSize()).toBe('3');
  });

  it('un valor que no es JSON igual se puede inspeccionar', () => {
    const raw: ParsedEvent = { key: null, offset: 1, timestamp: 0, headers: {}, value: 'no-json', envelope: null, type: '?' };

    expect(render(raw).component.raw()).toContain('no-json');
  });
});
