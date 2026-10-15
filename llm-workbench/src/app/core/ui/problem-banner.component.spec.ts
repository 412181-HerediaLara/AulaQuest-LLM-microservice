import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ProblemDetail } from '../http/problem-detail.model';
import { ProblemBannerComponent } from './problem-banner.component';

function render(problem: ProblemDetail | null): { fixture: ReturnType<typeof TestBed.createComponent<ProblemBannerComponent>>; element: HTMLElement } {
  const fixture = TestBed.createComponent(ProblemBannerComponent);
  fixture.componentRef.setInput('problem', problem);
  fixture.detectChanges();
  return { fixture, element: fixture.nativeElement as HTMLElement };
}

describe('ProblemBannerComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('no renderiza nada sin problema activo', () => {
    const { element } = render(null);
    expect(element.querySelector('.wb-problem-banner')).toBeNull();
  });

  it('muestra status, código, mensaje humano, detalle, requestId y referencias faltantes', () => {
    const { element } = render({
      status: 409,
      code: 'CALIBRATION_ACTIVATION_CONFLICT',
      title: 'Conflicto',
      detail: 'El preview quedó obsoleto',
      requestId: 'req-123',
      missing_references: ['rubricVersionId', 'goldenSetVersionId']
    });

    const banner = element.querySelector('.wb-problem-banner');
    expect(banner).not.toBeNull();
    expect(banner?.getAttribute('role')).toBe('alert');
    expect(banner?.textContent).toContain('HTTP 409');
    expect(banner?.textContent).toContain('CALIBRATION_ACTIVATION_CONFLICT');
    expect(banner?.textContent).toContain('Conflicto');
    expect(banner?.textContent).toContain('La confirmación de migración quedó obsoleta');
    expect(banner?.textContent).toContain('El preview quedó obsoleto');
    expect(banner?.textContent).toContain('req-123');
    const references = Array.from(banner?.querySelectorAll('.wb-problem-banner__refs li') ?? []);
    expect(references.map((item) => item.textContent)).toEqual(['rubricVersionId', 'goldenSetVersionId']);
  });

  it('omite el detalle cuando coincide con el mensaje humano', () => {
    const { element } = render({
      status: 404,
      code: 'NOT_FOUND',
      detail: 'No se encontró el recurso solicitado.'
    });

    expect(element.querySelector('.wb-problem-banner__detail')).toBeNull();
    expect(element.querySelector('.wb-problem-banner__message')?.textContent).toContain('No se encontró el recurso solicitado.');
  });

  it('en 401 ofrece recuperar la sesión y oculta código, título y detalle', () => {
    const target = document.createElement('div');
    target.id = 'wb-lab-session-selector';
    const scrollIntoView = vi.fn();
    target.scrollIntoView = scrollIntoView;
    document.body.appendChild(target);

    const { element } = render({
      status: 401,
      code: 'UNAUTHORIZED',
      title: 'Unauthorized',
      detail: 'Token vencido'
    });

    expect(element.querySelector('.wb-problem-banner__code')).toBeNull();
    expect(element.querySelector('.wb-problem-banner__title')).toBeNull();
    expect(element.querySelector('.wb-problem-banner__detail')).toBeNull();
    const link = element.querySelector('.wb-problem-banner__recovery') as HTMLAnchorElement;
    expect(link).not.toBeNull();
    link.click();
    expect(scrollIntoView).toHaveBeenCalled();

    target.remove();
  });

  it('usa tono danger sin código ni título y permite cerrar la alerta', () => {
    const { fixture, element } = render({ status: 500 });
    const dismiss = vi.fn();
    fixture.componentInstance.dismiss.subscribe(dismiss);

    expect(element.querySelector('.wb-problem-banner__code')).toBeNull();
    expect(element.querySelector('.wb-problem-banner__request')).toBeNull();
    expect(element.querySelector('.wb-problem-banner__refs')).toBeNull();

    const closeButton = element.querySelector('button');
    expect(closeButton).not.toBeNull();
    closeButton?.click();
    expect(dismiss).toHaveBeenCalled();
  });
});
