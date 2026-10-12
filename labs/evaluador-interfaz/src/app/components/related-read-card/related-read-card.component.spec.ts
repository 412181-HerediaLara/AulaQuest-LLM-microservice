import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { HttpExchange } from '../../models/evaluador.models';
import { RELATED_READS } from '../../scenarios/demo-content';
import { RelatedReadCardComponent } from './related-read-card.component';

const answer = (status: number, body: unknown): HttpExchange => ({
  method: 'GET', url: '/x', profile: 'admin', status, ms: 5, body, problem: null,
});

describe('RelatedReadCardComponent', () => {
  const render = (exchange: HttpExchange | null) => {
    const fixture = TestBed.createComponent(RelatedReadCardComponent);
    fixture.componentRef.setInput('read', RELATED_READS[0]);
    fixture.componentRef.setInput('exchange', exchange);
    fixture.detectChanges();
    return fixture.componentInstance;
  };

  it('sin consultar todavía', () => {
    expect(render(null).verdict().text).toBe('sin consultar');
  });

  it('200 muestra la respuesta', () => {
    const card = render(answer(200, { model_deployment_id: 'd1' }));

    expect(card.verdict().tone).toBe('green');
    expect(card.body()).toContain('d1');
  });

  it('404 es «no hay datos» y un 5xx pide revisar', () => {
    expect(render(answer(404, null)).verdict().text).toBe('no hay datos (404)');
    expect(render(answer(503, null)).verdict().text).toBe('revisar (HTTP 503)');
    expect(render(answer(0, null)).verdict().text).toBe('sin conexión');
  });
});
