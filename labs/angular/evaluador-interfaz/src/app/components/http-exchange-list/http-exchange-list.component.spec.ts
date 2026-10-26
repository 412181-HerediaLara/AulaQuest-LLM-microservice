import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { HttpExchange } from '../../models/evaluador.models';
import { HttpExchangeListComponent } from './http-exchange-list.component';

const exchange: HttpExchange = {
  method: 'POST',
  url: '/demo/kafka/publish',
  profile: 'kafka',
  requestBody: { value: '{}' },
  status: 200,
  ms: 12,
  body: { offset: 3 },
  problem: null,
};

describe('HttpExchangeListComponent', () => {
  it('sin pedidos no muestra nada', () => {
    const fixture = TestBed.createComponent(HttpExchangeListComponent);
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).querySelector('details')).toBeNull();
  });

  it('muestra cada pedido con su identidad, cuerpo y respuesta', () => {
    const fixture = TestBed.createComponent(HttpExchangeListComponent);
    fixture.componentRef.setInput('calls', [exchange, { ...exchange, status: 0, requestBody: undefined, body: null }]);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;

    expect(el.querySelector('summary')?.textContent).toContain('(2)');
    expect(el.textContent).toContain('POST /demo/kafka/publish');
    expect(el.textContent).toContain('puente Kafka');
    expect(fixture.componentInstance.render(exchange)).toContain('"offset": 3');
    expect(el.textContent).toContain('sin respuesta');
  });
});
