import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { ProblemDetailCalloutComponent } from './problem-detail-callout.component';

describe('ProblemDetailCalloutComponent', () => {
  let fixture: ComponentFixture<ProblemDetailCalloutComponent>;
  let component: ProblemDetailCalloutComponent;

  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [ProblemDetailCalloutComponent] }).compileComponents();
    fixture = TestBed.createComponent(ProblemDetailCalloutComponent);
    component = fixture.componentInstance;
  });

  const show = (problem: unknown): HTMLElement => {
    fixture.componentRef.setInput('problem', problem);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  };

  it('sin problema no muestra nada', () => {
    expect(show(null).querySelector('[role="alert"]')).toBeNull();
  });

  it('400: explica que hay datos inválidos y lista las violaciones', () => {
    const el = show({ status: 400, title: 'Bad Request', detail: 'transcript no es JSON', violations: ['transcript'] });

    expect(component.displayTitle()).toBe('HTTP 400 — La solicitud tiene datos inválidos');
    expect(el.textContent).toContain('transcript no es JSON');
    expect(component.violations()).toEqual(['transcript']);
  });

  it('429: avisa que hay que esperar y cuánto', () => {
    show({ status: 429, title: 'Too Many Requests', retry_after: 30 });

    expect(component.displayTitle()).toContain('Demasiadas solicitudes');
    expect(component.retryAfter()).toBe('30 s');
  });

  it('5xx: lo presenta como falla del servicio', () => {
    show({ status: 503, title: 'Service Unavailable' });

    expect(component.displayTitle()).toBe('HTTP 503 — El servicio falló: reintentá más tarde');
  });

  it('se anuncia a los lectores de pantalla', () => {
    const el = show({ status: 500 });

    expect(el.querySelector('[role="alert"]')?.getAttribute('aria-live')).toBe('assertive');
  });

  it('cerrar solo emite dismiss', () => {
    let dismissed = 0;
    component.dismiss.subscribe(() => dismissed++);

    component.dismiss.emit();

    expect(dismissed).toBe(1);
  });
});
