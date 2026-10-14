import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { CalibrationStore } from '../data-access/calibration-store';
import type { ActivationPreview } from '../models/calibration.models';
import {
  ActivationDialogComponent,
  CONFLICT_MESSAGE,
  NETWORK_MESSAGE,
  NO_ACTIVE_CALIBRATION_MESSAGE
} from './activation-dialog.component';

const preview = (): ActivationPreview => ({
  previewToken: 'token-1',
  migrableChallengeIds: ['challenge-a', 'challenge-b'],
  lockedChallengeIds: ['challenge-locked']
});

function build(overrides: Partial<Record<'previewActivation' | 'activateCalibration', unknown>> = {}) {
  const previewActivation = overrides.previewActivation ?? vi.fn(() => of(preview()));
  const activateCalibration = overrides.activateCalibration ?? vi.fn(() => of({ courseId: 'course-1', calibrationRunId: 'run-1', activatedAt: '2026-10-11T00:00:00Z' }));
  TestBed.configureTestingModule({
    providers: [
      { provide: CalibrationStore, useValue: { previewActivation, activateCalibration } }
    ]
  });
  const fixture = TestBed.createComponent(ActivationDialogComponent);
  fixture.componentRef.setInput('courseId', 'course-1');
  fixture.componentRef.setInput('runId', 'run-1');
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, previewActivation, activateCalibration };
}

describe('ActivationDialogComponent', () => {
  it('no renderiza el contenido cuando no es visible', () => {
    const { fixture, element } = build();
    fixture.componentRef.setInput('visible', false);
    fixture.detectChanges();

    expect(element.querySelector('.wb-activation-dialog')).toBeNull();
  });

  it('muestra el paso de preview vacío con su acción', () => {
    const { element } = build();

    expect(element.querySelector('.wb-activation-dialog__empty')).not.toBeNull();
    expect(element.querySelector('.wb-activation-dialog__primary')?.textContent).toContain('Generar preview');
  });

  it('genera el preview, selecciona todos los migrables y muestra el desglose', () => {
    const { fixture, component, element, previewActivation } = build();

    component.requestPreview();
    fixture.detectChanges();

    expect(previewActivation).toHaveBeenCalledWith('course-1', 'run-1');
    expect(component.preview()).not.toBeNull();
    expect(component.selectedIds()).toEqual(['challenge-a', 'challenge-b']);
    expect(component.step()).toBe('PREVIEW');
    expect(element.querySelector('wb-activation-preview')).not.toBeNull();
  });

  it('no vuelve a pedir el preview mientras hay una operación en curso', () => {
    const { component, previewActivation } = build();
    component.loadingPreview.set(true);

    component.requestPreview();
    component.loadingPreview.set(false);
    component.submitting.set(true);
    component.requestPreview();

    expect(previewActivation).not.toHaveBeenCalled();
  });

  it('muestra el aviso de conflicto cuando el backend responde 409', () => {
    const { fixture, component, element } = build({
      previewActivation: vi.fn(() => throwError(() => new HttpErrorResponse({ status: 409 })))
    });

    component.requestPreview();
    fixture.detectChanges();

    expect(component.errorMessage()).toBe(CONFLICT_MESSAGE);
    expect(component.preview()).toBeNull();
    expect(element.querySelector('.wb-activation-dialog__notice-text')?.textContent).toContain(CONFLICT_MESSAGE);
  });

  it('traduce el 404 a un aviso amigable de calibración activa', () => {
    const { component } = build({
      previewActivation: vi.fn(() => throwError(() => new HttpErrorResponse({ status: 404 })))
    });

    component.requestPreview();

    expect(component.errorMessage()).toBe(NO_ACTIVE_CALIBRATION_MESSAGE);
  });

  it('usa el mensaje de red ante un fallo desconocido', () => {
    const { component } = build({
      previewActivation: vi.fn(() => throwError(() => new Error('boom')))
    });

    component.requestPreview();

    expect(component.errorMessage()).toBe(NETWORK_MESSAGE);
  });

  it('avanza a confirmación solo si hay un preview vigente', () => {
    const { component } = build();
    component.goToConfirm();
    expect(component.step()).toBe('PREVIEW');

    component.requestPreview();
    component.goToConfirm();
    expect(component.step()).toBe('CONFIRM');
  });

  it('actualiza la selección al cambiar los desafíos', () => {
    const { component } = build();
    component.onSelectionChange(['challenge-b']);

    expect(component.selectedIds()).toEqual(['challenge-b']);
    expect(component.selectionCount()).toBe(1);
  });

  it('vuelve al preview limpiando todo si hubo conflicto', () => {
    const { component } = build();
    component.requestPreview();
    component.step.set('CONFIRM');
    component.conflictMessage.set(CONFLICT_MESSAGE);

    component.backToPreview();

    expect(component.step()).toBe('PREVIEW');
    expect(component.preview()).toBeNull();
    expect(component.selectedIds()).toEqual([]);
  });

  it('confirma la activación y emite el runId', () => {
    const { component, activateCalibration } = build();
    const activated: string[] = [];
    component.activated.subscribe((id) => activated.push(id));
    component.requestPreview();
    component.step.set('CONFIRM');

    component.confirm();

    expect(activateCalibration).toHaveBeenCalledWith('course-1', 'run-1', {
      previewToken: 'token-1',
      challengeIds: ['challenge-a', 'challenge-b']
    });
    expect(activated).toEqual(['run-1']);
  });

  it('no confirma si no hay preview o ya está enviando', () => {
    const { component, activateCalibration } = build();
    component.confirm();
    expect(activateCalibration).not.toHaveBeenCalled();

    component.requestPreview();
    component.submitting.set(true);
    component.confirm();
    expect(activateCalibration).not.toHaveBeenCalled();
  });

  it('ante 409 al confirmar vuelve al preview y avisa del token consumido', () => {
    const { component } = build({
      activateCalibration: vi.fn(() => throwError(() => new HttpErrorResponse({ status: 409 })))
    });
    component.requestPreview();
    component.step.set('CONFIRM');

    component.confirm();

    expect(component.conflictMessage()).toBe(CONFLICT_MESSAGE);
    expect(component.preview()).toBeNull();
    expect(component.selectedIds()).toEqual([]);
    expect(component.step()).toBe('PREVIEW');
  });

  it('ante un fallo genérico al confirmar muestra el error sin salir del paso', () => {
    const { component } = build({
      activateCalibration: vi.fn(() => throwError(() => new HttpErrorResponse({ status: 500 })))
    });
    component.requestPreview();
    component.step.set('CONFIRM');

    component.confirm();

    expect(component.errorMessage()).toBe(NETWORK_MESSAGE);
    expect(component.step()).toBe('CONFIRM');
  });

  it('emite el cierre cuando el usuario cancela', () => {
    const { component } = build();
    const closed = vi.fn();
    component.closed.subscribe(closed);

    component.close();

    expect(closed).toHaveBeenCalledOnce();
  });

  it('genera el preview al pulsar el botón del estado vacío', () => {
    const { element, previewActivation } = build();
    const button = element.querySelector<HTMLButtonElement>('.wb-activation-dialog__primary');

    button?.click();

    expect(previewActivation).toHaveBeenCalledWith('course-1', 'run-1');
  });

  it('regenera el preview desde el aviso de conflicto', () => {
    const { fixture, component, element, previewActivation } = build();
    component.conflictMessage.set(CONFLICT_MESSAGE);
    fixture.detectChanges();
    const regenerate = element.querySelector<HTMLButtonElement>('.wb-activation-dialog__regenerate');

    regenerate?.click();

    expect(previewActivation).toHaveBeenCalledTimes(1);
    expect(component.conflictMessage()).toBeNull();
  });

  it('avanza a confirmación al pulsar el botón y vuelve al preview', () => {
    const { fixture, component, element } = build();
    component.requestPreview();
    fixture.detectChanges();
    element.querySelector<HTMLButtonElement>('.wb-activation-dialog__primary')?.click();
    fixture.detectChanges();
    expect(component.step()).toBe('CONFIRM');

    element.querySelector<HTMLButtonElement>('.wb-activation-dialog__secondary')?.click();
    fixture.detectChanges();
    expect(component.step()).toBe('PREVIEW');
  });

  it('cancela al pulsar Cancelar', () => {
    const { component, element } = build();
    const closed = vi.fn();
    component.closed.subscribe(closed);

    element.querySelector<HTMLButtonElement>('.wb-activation-dialog__secondary')?.click();

    expect(closed).toHaveBeenCalledOnce();
  });

  it('confirma la activación al pulsar el botón primario en el paso 2', () => {
    const { fixture, component, element, activateCalibration } = build();
    component.requestPreview();
    component.goToConfirm();
    fixture.detectChanges();

    element.querySelector<HTMLButtonElement>('.wb-activation-dialog__primary')?.click();

    expect(activateCalibration).toHaveBeenCalledWith('course-1', 'run-1', {
      previewToken: 'token-1',
      challengeIds: ['challenge-a', 'challenge-b']
    });
  });

  it('al llegar a confirmación resume cuántos desafíos se migran', () => {
    const { fixture, component, element } = build();
    component.requestPreview();
    component.goToConfirm();
    fixture.detectChanges();

    expect(element.querySelector('.wb-activation-dialog__summary')?.textContent).toContain('2 desafío');
  });
});
