import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { ServiceHealthBarComponent } from './service-health-bar.component';

describe('ServiceHealthBarComponent', () => {
  it('describe cada dependencia según su estado', () => {
    const fixture = TestBed.createComponent(ServiceHealthBarComponent);
    const component = fixture.componentInstance;

    expect(component.textOf({ label: 'llm-service', state: 'checking' })).toBe('verificando llm-service…');
    expect(component.textOf({ label: 'llm-service', state: 'up' })).toBe('llm-service conectado');
    expect(component.textOf({ label: 'puente Kafka', state: 'down', detail: '502' })).toBe('puente Kafka no responde (502)');
    expect(component.toneOf({ label: 'x', state: 'down' })).toBe('red');
  });

  it('muestra una insignia por dependencia', () => {
    const fixture = TestBed.createComponent(ServiceHealthBarComponent);
    fixture.componentRef.setInput('checks', [
      { label: 'llm-service', state: 'up' },
      { label: 'puente Kafka', state: 'down' },
    ]);
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).querySelectorAll('generic-badge').length).toBe(2);
  });
});
