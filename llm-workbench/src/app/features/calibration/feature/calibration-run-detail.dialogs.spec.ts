import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { EMPTY, of } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { GoldenSetApiService } from '../../golden-sets/data-access/golden-set-api.service';
import { GoldenSetCorrectionService } from '../../golden-sets/data-access/golden-set-correction.service';
import type { ScoreCorrection } from '../../golden-sets/models/golden-set.models';
import { RubricApiService } from '../../rubrics/data-access/rubric-api.service';
import { CalibrationStore } from '../data-access/calibration-store';
import type { CalibrationMetricsResponse, CalibrationRun } from '../models/calibration.models';
import { ActivationDialogComponent } from '../ui/activation-dialog.component';
import { MetricsTableComponent } from '../ui/metrics-table.component';
import { RunMonitorComponent } from '../ui/run-monitor.component';
import { ScoreReviewDialogComponent } from '../ui/score-review-dialog.component';
import { CalibrationRunDetailComponent } from './calibration-run-detail.component';

const run = (overrides: Partial<CalibrationRun> = {}): CalibrationRun =>
  ({
    id: 'run-1',
    courseId: 'c-1',
    rubricVersionId: 'rub-1',
    goldenSetVersionId: 'gs-1',
    state: 'FAILED',
    createdAt: '2026-10-11T00:00:00Z',
    updatedAt: '2026-10-11T00:00:05Z',
    ...overrides
  }) as CalibrationRun;

const metrics: CalibrationMetricsResponse = {
  runId: 'run-1',
  maeFinal: 5,
  maxIndividualError: 50,
  dimensionErrors: { PROGRESSION: 50 },
  caseMetrics: [
    { caseId: 'case-4', subcriterionId: null, dimension: 'PROGRESSION', humanScore: 90, modelScore: 40, absoluteError: 50, threshold: 10 }
  ],
  passed: false
};

const correction: ScoreCorrection = {
  caseId: 'case-4',
  dimension: 'PROGRESSION',
  from: 90,
  to: 80,
  reason: 'El alumno resolvió sin ayuda.'
};

function build(options: {
  current?: CalibrationRun | null;
  metrics?: CalibrationMetricsResponse | null;
} = {}) {
  const loadMetrics = vi.fn(() => EMPTY);
  const publishCorrections = vi.fn().mockResolvedValue({ versionId: 'gs-2', version: 2 });
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      {
        provide: CalibrationStore,
        useValue: {
          currentRun: signal(options.current === undefined ? run() : options.current),
          metrics: signal(options.metrics === undefined ? metrics : options.metrics),
          canActivate: () => true,
          isTerminal: () => true,
          loading: signal(false),
          error: signal(null),
          pollRun: () => EMPTY,
          loadCurrentRun: () => EMPTY,
          loadMetrics,
          previewActivation: () => of({ previewToken: 't', migrableChallengeIds: [], lockedChallengeIds: [] }),
          activateCalibration: () => of({})
        }
      },
      { provide: GoldenSetApiService, useValue: { getGoldenSetDetail: vi.fn(() => of({ cases: [] })) } },
      { provide: RubricApiService, useValue: { getRubricDetail: vi.fn(() => of({ dimensions: [] })) } },
      { provide: GoldenSetCorrectionService, useValue: { publishCorrections } }
    ]
  });
  const fixture = TestBed.createComponent(CalibrationRunDetailComponent);
  fixture.componentRef.setInput('courseId', 'c-1');
  fixture.componentRef.setInput('runId', 'run-1');
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, loadMetrics, publishCorrections };
}

describe('CalibrationRunDetailComponent · diálogos y acciones', () => {
  it('abre y cierra el diálogo de activación', () => {
    const { component } = build();

    component.openActivation();
    expect(component.activationVisible()).toBe(true);

    component.closeActivation();
    expect(component.activationVisible()).toBe(false);
  });

  it('registra la activación confirmada y cierra el diálogo', () => {
    const { component } = build();
    component.openActivation();

    component.onActivated('run-1');

    expect(component.activatedRunId()).toBe('run-1');
    expect(component.activationVisible()).toBe(false);
  });

  it('abre el diálogo de activación cuando el monitor lo solicita', () => {
    const { fixture, component } = build();
    const monitor = fixture.debugElement.query(By.directive(RunMonitorComponent)).componentInstance as RunMonitorComponent;

    monitor.requestActivation();
    fixture.detectChanges();

    expect(component.activationVisible()).toBe(true);
    expect(fixture.nativeElement.querySelector('wb-activation-dialog')).not.toBeNull();
  });

  it('cierra el diálogo de activación al recibir su evento de cierre', () => {
    const { fixture, component } = build();
    component.openActivation();
    fixture.detectChanges();
    const dialog = fixture.debugElement.query(By.directive(ActivationDialogComponent)).componentInstance as ActivationDialogComponent;

    dialog.close();
    fixture.detectChanges();

    expect(component.activationVisible()).toBe(false);
  });

  it('carga las métricas al pulsar el botón', () => {
    const { fixture, element, loadMetrics } = build();
    fixture.detectChanges();
    const button = element.querySelector<HTMLButtonElement>('[data-testid="wb-load-metrics"]');

    button?.click();

    expect(loadMetrics).toHaveBeenCalledWith('c-1', 'run-1');
  });

  it('no carga métricas sin identificadores', () => {
    const { fixture, component, loadMetrics } = build();
    fixture.componentRef.setInput('courseId', '');
    fixture.detectChanges();

    component.loadMetrics();

    expect(loadMetrics).not.toHaveBeenCalled();
  });

  it('abre la revisión desde la tabla de métricas', () => {
    const { fixture, component } = build();
    const table = fixture.debugElement.query(By.directive(MetricsTableComponent)).componentInstance as MetricsTableComponent;
    void table;

    const reviewButton = fixture.nativeElement.querySelector('.wb-metrics-table__review') as HTMLButtonElement;
    expect(reviewButton).not.toBeNull();
    reviewButton.click();

    expect(component.reviewing()).not.toBeNull();
  });

  it('cierra la revisión al cancelar el diálogo de puntaje', () => {
    const { fixture, component } = build();
    component.reviewing.set({
      caseId: 'case-4', caseNumber: 4, subcriterionId: 'PROGRESSION', dimensionLabel: 'Progresión',
      humanScore: 90, modelScore: 40, absoluteError: 50, threshold: 10, overThreshold: true, reviewable: true
    });
    fixture.detectChanges();
    const dialog = fixture.debugElement.query(By.directive(ScoreReviewDialogComponent)).componentInstance as ScoreReviewDialogComponent;

    dialog.cancel();
    fixture.detectChanges();

    expect(component.reviewing()).toBeNull();
  });

  it('registra una corrección confirmada desde el diálogo', () => {
    const { fixture, component } = build();
    component.reviewing.set({
      caseId: 'case-4', caseNumber: 4, subcriterionId: 'PROGRESSION', dimensionLabel: 'Progresión',
      humanScore: 90, modelScore: 40, absoluteError: 50, threshold: 10, overThreshold: true, reviewable: true
    });
    fixture.detectChanges();
    const dialog = fixture.debugElement.query(By.directive(ScoreReviewDialogComponent)).componentInstance as ScoreReviewDialogComponent;

    dialog.chooseLevel(80);
    dialog.reason.set('El alumno resolvió sin ayuda.');
    dialog.confirm();
    fixture.detectChanges();

    expect(component.pending()).toHaveLength(1);
    expect(component.pending()[0]).toEqual(expect.objectContaining({ caseNumber: 4, dimensionLabel: 'Progresión', to: 80 }));
  });

  it('quita una corrección pendiente desde el panel', async () => {
    const { fixture, component } = build();
    component.reviewing.set({
      caseId: 'case-4', caseNumber: 4, subcriterionId: 'PROGRESSION', dimensionLabel: 'Progresión',
      humanScore: 90, modelScore: 40, absoluteError: 50, threshold: 10, overThreshold: true, reviewable: true
    });
    component.addCorrection(correction);
    fixture.detectChanges();
    const removeButton = Array.from(fixture.nativeElement.querySelectorAll('.wb-run-detail__corrections button'))
      .find((b) => (b as HTMLButtonElement).textContent?.includes('Quitar')) as HTMLButtonElement;

    removeButton.click();
    fixture.detectChanges();

    expect(component.pending()).toEqual([]);
  });

  it('publica y recalibra desde el panel de correcciones', async () => {
    const { fixture, component, publishCorrections } = build();
    component.reviewing.set({
      caseId: 'case-4', caseNumber: 4, subcriterionId: 'PROGRESSION', dimensionLabel: 'Progresión',
      humanScore: 90, modelScore: 40, absoluteError: 50, threshold: 10, overThreshold: true, reviewable: true
    });
    component.addCorrection(correction);
    fixture.detectChanges();
    const publishButton = Array.from(fixture.nativeElement.querySelectorAll('.wb-run-detail__corrections button'))
      .find((b) => (b as HTMLButtonElement).textContent?.includes('Publicar nueva versión')) as HTMLButtonElement;

    publishButton.click();
    await fixture.whenStable();

    expect(publishCorrections).toHaveBeenCalledWith('c-1', 'gs-1', [expect.objectContaining(correction)]);
  });

  it('no abre la revisión si no hay una corrida en curso', async () => {
    const { component } = build({ current: null });

    await component.openReview({
      caseId: 'case-4', caseNumber: 4, subcriterionId: 'PROGRESSION', dimensionLabel: 'Progresión',
      humanScore: 90, modelScore: 40, absoluteError: 50, threshold: 10, overThreshold: true, reviewable: true
    });

    expect(component.reviewing()).toBeNull();
  });

  it('descarta la revisión si la celda cambió mientras cargaba el contexto', async () => {
    const { component } = build();
    const row = {
      caseId: 'case-4', caseNumber: 4, subcriterionId: 'PROGRESSION', dimensionLabel: 'Progresión',
      humanScore: 90, modelScore: 40, absoluteError: 50, threshold: 10, overThreshold: true, reviewable: true
    };

    const pending = component.openReview(row);
    component.reviewing.set({ ...row, caseId: 'otro' });
    await pending;

    expect(component.reviewTranscript()).toEqual([]);
    expect(component.reviewAnchors()).toBeNull();
  });

  it('muestra el resultado de la activación', () => {
    const { fixture, component } = build();

    component.onActivated('run-1');
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('[data-testid="wb-activation-success"]')?.textContent).toContain('Calibración activada: run-1');
  });
});
