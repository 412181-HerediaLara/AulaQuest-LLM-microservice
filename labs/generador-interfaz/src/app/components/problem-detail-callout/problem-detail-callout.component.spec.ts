import { ComponentFixture, TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { ProblemDetailCalloutComponent } from './problem-detail-callout.component';

describe('ProblemDetailCalloutComponent', () => {
  let component: ProblemDetailCalloutComponent;
  let fixture: ComponentFixture<ProblemDetailCalloutComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ProblemDetailCalloutComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(ProblemDetailCalloutComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('debe crearse correctamente', () => {
    expect(component).toBeTruthy();
  });

  it('formatea título HTTP y detalle de ProblemDetail', () => {
    fixture.componentRef.setInput('problem', {
      status: 400,
      title: 'Bad Request',
      detail: 'La suma de porcentajes debe ser 100.',
    });
    fixture.detectChanges();

    expect(component.displayTitle()).toBe('HTTP 400 — Bad Request');
    expect(component.displayDetail()).toBe('La suma de porcentajes debe ser 100.');
  });

  it('formatea tiempo de espera ante retry_after en 429', () => {
    fixture.componentRef.setInput('problem', {
      status: 429,
      title: 'Too Many Requests',
      retry_after: 45,
    });
    fixture.detectChanges();

    expect(component.retryAfter()).toBe('45 s');
  });
});
