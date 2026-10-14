import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type {
  ActivateCalibrationRequest,
  ActiveCalibration,
  ActivationPreview,
  CalibrationHistoryPage,
  CalibrationRun,
  ChallengeAssignment,
  CourseChallenge,
  ChallengeDraftRequest,
  ChallengeOverlay,
  PendingEvaluation,
  RawCalibrationMetrics,
  RebaseRequest,
  RebaseResult,
  StabilityGroup,
  StartCalibrationRequest
} from '../models/calibration.models';
import { CalibrationApiService } from './calibration-api.service';
import { CalibrationStore, friendlyStatusMessage, isOverlayMissing } from './calibration-store';

describe('CalibrationStore', () => {
  let store: CalibrationStore;
  let context: WorkbenchContextStore;
  let controller: HttpTestingController;

  const mockRun: CalibrationRun = {
    id: 'run-1',
    courseId: 'course-calib-101',
    rubricVersionId: 'rub-1',
    goldenSetVersionId: 'gs-1',
    state: 'RUNNING',
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z'
  };

  const mockPassedRun: CalibrationRun = {
    ...mockRun,
    state: 'PASSED'
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        WorkbenchContextStore,
        CalibrationApiService,
        CalibrationStore
      ]
    });

    store = TestBed.inject(CalibrationStore);
    context = TestBed.inject(WorkbenchContextStore);
    controller = TestBed.inject(HttpTestingController);

    context.setCourseId('course-calib-101');
  });

  afterEach(() => {
    vi.useRealTimers();
    controller.verify();
  });

  it('continues after transient failures and never cancels an in-flight poll', () => {
    vi.useFakeTimers();
    const subscription = store.pollRun('course-calib-101', 'run-1', 10).subscribe();
    const url = (request: { url: string }) => request.url.endsWith('/courses/course-calib-101/calibrations/run-1');
    vi.advanceTimersByTime(0);
    const first = controller.expectOne(url);
    vi.advanceTimersByTime(20);
    expect(controller.match(url)).toHaveLength(0);
    first.flush({ detail: 'temporary failure' }, { status: 503, statusText: 'Service Unavailable' });

    vi.advanceTimersByTime(10);
    const retry = controller.expectOne(url);
    retry.flush({ ...mockRun, state: 'RUNNING' });
    expect(store.currentRun()?.state).toBe('RUNNING');
    expect(store.error()).toBeNull();
    subscription.unsubscribe();
  });

  it('retains loading and error state until all parallel commands finish', () => {
    store.loadHistory('course-calib-101').subscribe({ error: () => undefined });
    store.loadStabilityGroups('course-calib-101').subscribe();
    const history = controller.expectOne((r) => r.url.endsWith('/courses/course-calib-101/calibration-history'));
    const stability = controller.expectOne((r) => r.url.endsWith('/courses/course-calib-101/calibrations/stability-groups'));

    history.flush({ detail: 'failure' }, { status: 503, statusText: 'Service Unavailable' });
    expect(store.loading()).toBe(true);
    expect(store.error()).not.toBeNull();

    stability.flush({ items: [] });
    expect(store.loading()).toBe(false);
    expect(store.error()).not.toBeNull();
  });

  it('inicia con estado limpio por defecto', () => {
    expect(store.runs()).toEqual([]);
    expect(store.history()).toBeNull();
    expect(store.currentRun()).toBeNull();
    expect(store.metrics()).toBeNull();
    expect(store.activeCalibration()).toBeNull();
    expect(store.assignments()).toEqual([]);
    expect(store.pendingEvaluations()).toEqual([]);
    expect(store.stabilityGroups()).toEqual([]);
    expect(store.preview()).toBeNull();
    expect(store.overlay()).toBeNull();
    expect(store.rebaseResult()).toBeNull();
    expect(store.loading()).toBe(false);
    expect(store.error()).toBeNull();
    expect(store.isTerminal()).toBe(false);
    expect(store.canActivate()).toBe(false);
    expect(store.hasActiveCalibration()).toBe(false);
    expect(store.passed()).toBe(false);
  });

  it('loadRuns carga corridas del curso y actualiza runsState', async () => {
    const promise = firstValueFrom(store.loadRuns('course-calib-101'));
    expect(store.loading()).toBe(true);

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/calibrations')
    );
    req.flush({ items: [mockRun] });

    const runs = await promise;
    expect(store.loading()).toBe(false);
    expect(runs).toEqual([mockRun]);
    expect(store.runs()).toEqual([mockRun]);
  });

  it('loadHistory carga historial paginado y actualiza historyState', async () => {
    const page: CalibrationHistoryPage = {
      items: [mockRun],
      page: 0,
      size: 20,
      totalElements: 1
    };

    const promise = firstValueFrom(store.loadHistory('course-calib-101', 0, 20));

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/calibration-history')
    );
    req.flush(page);

    const res = await promise;
    expect(res).toEqual(page);
    expect(store.history()).toEqual(page);
  });

  it('loadCurrentRun carga una corrida y actualiza computeds isTerminal y canActivate', async () => {
    const promise = firstValueFrom(store.loadCurrentRun('course-calib-101', 'run-1'));

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/calibrations/run-1')
    );
    req.flush(mockPassedRun);

    const res = await promise;
    expect(res).toEqual(mockPassedRun);
    expect(store.currentRun()).toEqual(mockPassedRun);
    expect(store.isTerminal()).toBe(true);
    expect(store.canActivate()).toBe(true);
  });

  it('loadMetrics agrega métricas crudas a proyección PAR-14', async () => {
    const rawMetrics: RawCalibrationMetrics = {
      runId: 'run-1',
      metrics: [
        {
          caseId: 'c-1',
          subcriterionId: 'dim1',
          humanScore: 80,
          modelScore: 82,
          absoluteError: 2,
          threshold: 5
        },
        {
          caseId: 'c-2',
          subcriterionId: 'dim1',
          humanScore: 90,
          modelScore: 94,
          absoluteError: 4,
          threshold: 5
        }
      ]
    };

    const promise = firstValueFrom(store.loadMetrics('course-calib-101', 'run-1'));

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/calibrations/run-1/metrics')
    );
    req.flush(rawMetrics);

    const res = await promise;
    expect(res.maeFinal).toBe(3);
    expect(res.maxIndividualError).toBe(4);
    expect(res.passed).toBe(true);
    expect(store.metrics()?.passed).toBe(true);
    expect(store.maePass()).toBe(true);
    expect(store.maxErrorPass()).toBe(true);
    expect(store.passed()).toBe(true);
  });

  it('loadMetrics usa el MAE y el error máximo oficiales de la corrida ya cargada', async () => {
    const runPromise = firstValueFrom(store.loadCurrentRun('course-calib-101', 'run-oficial'));
    controller
      .expectOne((r) => r.url.endsWith('/courses/course-calib-101/calibrations/run-oficial'))
      .flush({ ...mockRun, id: 'run-oficial', state: 'FAILED', maeFinal: 3.9, maxIndividualError: 30 });
    await runPromise;

    const promise = firstValueFrom(store.loadMetrics('course-calib-101', 'run-oficial'));
    controller
      .expectOne((r) => r.url.endsWith('/courses/course-calib-101/calibrations/run-oficial/metrics'))
      .flush({
        runId: 'run-oficial',
        metrics: [
          { caseId: 'c-1', subcriterionId: null, dimension: 'PROGRESSION', humanScore: 90, modelScore: 60, absoluteError: 30, threshold: 10 },
          { caseId: 'c-2', subcriterionId: null, dimension: 'PROGRESSION', humanScore: 90, modelScore: 90, absoluteError: 0, threshold: 10 }
        ]
      });

    const res = await promise;
    expect(res.maeFinal).toBe(3.9);
    expect(res.maxIndividualError).toBe(30);
    expect(res.dimensionErrors).toEqual({ PROGRESSION: 30 });
    expect(store.maePass()).toBe(true);
    expect(store.maxErrorPass()).toBe(false);
    expect(store.passed()).toBe(false);
  });

  it('loadMetrics ignora las cifras de otra corrida cargada', async () => {
    const runPromise = firstValueFrom(store.loadCurrentRun('course-calib-101', 'otra'));
    controller
      .expectOne((r) => r.url.endsWith('/courses/course-calib-101/calibrations/otra'))
      .flush({ ...mockRun, id: 'otra', maeFinal: 99, maxIndividualError: 99 });
    await runPromise;

    const promise = firstValueFrom(store.loadMetrics('course-calib-101', 'run-1'));
    controller
      .expectOne((r) => r.url.endsWith('/courses/course-calib-101/calibrations/run-1/metrics'))
      .flush({
        runId: 'run-1',
        metrics: [{ caseId: 'c-1', subcriterionId: 'd', humanScore: 80, modelScore: 82, absoluteError: 2, threshold: 5 }]
      });

    expect((await promise).maeFinal).toBe(2);
  });

  it('loadStabilityGroups carga grupos de estabilidad', async () => {
    const groups: readonly StabilityGroup[] = [
      { groupKey: 'g-1', maeSpread: 0.2, runs: [mockRun] }
    ];

    const promise = firstValueFrom(store.loadStabilityGroups('course-calib-101'));

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/calibrations/stability-groups')
    );
    req.flush({ items: groups });

    const res = await promise;
    expect(res).toEqual(groups);
    expect(store.stabilityGroups()).toEqual(groups);
  });

  it('loadActiveCalibration y activateCalibration gestionan calibración activa', async () => {
    const active: ActiveCalibration = {
      courseId: 'course-calib-101',
      calibrationRunId: 'run-1',
      activatedAt: '2026-01-01T00:00:00Z'
    };

    const promiseLoad = firstValueFrom(store.loadActiveCalibration('course-calib-101'));
    const reqGet = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/active-calibration')
    );
    reqGet.flush(active);

    const resLoad = await promiseLoad;
    expect(resLoad).toEqual(active);
    expect(store.activeCalibration()).toEqual(active);
    expect(store.hasActiveCalibration()).toBe(true);

    const preview: ActivationPreview = {
      previewToken: 'tok-1',
      migrableChallengeIds: ['ch-1'],
      lockedChallengeIds: []
    };
    const promisePreview = firstValueFrom(store.previewActivation('course-calib-101', 'run-1'));
    const reqPrev = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/calibrations/run-1/activate-preview')
    );
    reqPrev.flush(preview);
    await promisePreview;
    expect(store.preview()).toEqual(preview);

    const activateBody: ActivateCalibrationRequest = {
      previewToken: 'tok-1',
      challengeIds: ['ch-1']
    };
    const promiseAct = firstValueFrom(
      store.activateCalibration('course-calib-101', 'run-1', activateBody)
    );
    const reqAct = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/calibrations/run-1/activate')
    );
    reqAct.flush(active);
    await promiseAct;

    expect(store.activeCalibration()).toEqual(active);
    expect(store.preview()).toBeNull();
  });

  it('loadCourseChallenges carga todos los desafíos y reset() los vacía', async () => {
    const challenges: readonly CourseChallenge[] = [
      { id: 'ch-1', title: 'Publicado', status: 'PUBLISHED' },
      { id: 'ch-2', title: 'Archivado', status: 'ARCHIVED' }
    ];
    expect(store.challenges()).toEqual([]);

    const promise = firstValueFrom(store.loadCourseChallenges('course-calib-101'));
    controller
      .expectOne((r) => r.url.endsWith('/courses/course-calib-101/challenges'))
      .flush({ items: challenges });
    await promise;
    expect(store.challenges()).toEqual(challenges);

    store.reset();
    expect(store.challenges()).toEqual([]);
  });

  it('loadCourseChallenges expone el error si Desafíos no está disponible (503)', async () => {
    const promise = firstValueFrom(store.loadCourseChallenges('course-calib-101')).catch(() => undefined);
    controller
      .expectOne((r) => r.url.endsWith('/courses/course-calib-101/challenges'))
      .flush(
        { type: 'about:blank', title: 'Service Unavailable', status: 503, detail: 'Desafíos no está disponible' },
        { status: 503, statusText: 'Service Unavailable' }
      );
    await promise;

    expect(store.challenges()).toEqual([]);
    expect(store.error()?.detail).toBe('Desafíos no está disponible');
  });

  it('loadChallengeAssignments y loadPendingEvaluations consultan estado', async () => {
    const asg: readonly ChallengeAssignment[] = [{ challengeId: 'ch-1', calibrationRunId: 'run-1' }];
    const pending: readonly PendingEvaluation[] = [
      {
        id: 'pe-1',
        attemptId: 'att-1',
        assignmentId: 'asg-1',
        calibrationRunId: 'run-1',
        state: 'PENDING',
        reason: 'RECALIBRATION',
        queuedAt: '2026-01-01'
      }
    ];

    const promiseAsg = firstValueFrom(store.loadChallengeAssignments('course-calib-101'));
    const reqAsg = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/challenge-calibration-assignments')
    );
    reqAsg.flush({ items: asg });
    await promiseAsg;
    expect(store.assignments()).toEqual(asg);

    const promisePend = firstValueFrom(store.loadPendingEvaluations('course-calib-101'));
    const reqPend = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/pending-evaluations')
    );
    reqPend.flush({ items: pending });
    await promisePend;
    expect(store.pendingEvaluations()).toEqual(pending);
  });

  it('startCalibration inicia calibración y actualiza currentRunState', async () => {
    const body: StartCalibrationRequest = { rubricVersionId: 'rub-1', goldenSetVersionId: 'gs-1' };
    const promise = firstValueFrom(store.startCalibration('course-calib-101', body, 'idem-start'));

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/calibrations')
    );
    req.flush(mockRun);

    const res = await promise;
    expect(res).toEqual(mockRun);
    expect(store.currentRun()).toEqual(mockRun);
  });

  it('loadChallengeOverlay, saveChallengeDraft, rebaseChallenge y getReviews manejan jerarquía', async () => {
    const overlay: ChallengeOverlay = {
      challengeId: 'ch-1',
      courseId: 'course-calib-101',
      baselineRunId: 'run-1',
      revision: 1,
      state: 'READY',
      goldenSetMode: 'INHERITED'
    };

    const promiseOver = firstValueFrom(store.loadChallengeOverlay('course-calib-101', 'ch-1'));
    const reqOver = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/challenge-calibrations/ch-1/reviews')
    );
    reqOver.flush(overlay);
    await promiseOver;
    expect(store.overlay()).toEqual(overlay);

    const draftBody: ChallengeDraftRequest = { goldenSetVersionId: 'gs-2' };
    const promiseDraft = firstValueFrom(store.saveChallengeDraft('course-calib-101', 'ch-1', draftBody));
    const reqDraft = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/challenge-calibrations/ch-1/draft')
    );
    reqDraft.flush(overlay);
    await promiseDraft;

    const rebaseBody: RebaseRequest = { baselineRunId: 'run-2', expectedRevision: 1 };
    const rebaseRes: RebaseResult = { status: 'APPLIED' };
    const promiseRebase = firstValueFrom(store.rebaseChallenge('course-calib-101', 'ch-1', rebaseBody));
    const reqRebase = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/challenge-calibrations/ch-1/rebase')
    );
    reqRebase.flush(rebaseRes);
    await promiseRebase;
    expect(store.rebaseResult()).toEqual(rebaseRes);

    const promiseRev = firstValueFrom(store.getReviews('course-calib-101', 'ch-1'));
    const reqRev = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/challenge-calibrations/ch-1/reviews')
    );
    reqRev.flush(overlay);
    await promiseRev;
  });

  it('reset limpia el estado completo del store', async () => {
    // Ponemos estado
    const promise = firstValueFrom(store.loadRuns('course-calib-101'));
    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-calib-101/calibrations')
    );
    req.flush({ items: [mockRun] });
    await promise;

    expect(store.runs().length).toBe(1);

    store.reset();

    expect(store.runs()).toEqual([]);
    expect(store.currentRun()).toBeNull();
    expect(store.metrics()).toBeNull();
    expect(store.activeCalibration()).toBeNull();
    expect(store.assignments()).toEqual([]);
    expect(store.loading()).toBe(false);
  });

  describe('subcalibración de un desafío', () => {
    const overlay = {
      challengeId: 'ch-1',
      courseId: 'course-calib-101',
      baselineRunId: 'run-1',
      revision: 1,
      state: 'DRAFT',
      goldenSetMode: 'INHERITED'
    } as unknown as ChallengeOverlay;
    const overlayUrl = (request: { url: string }) => request.url.endsWith('/courses/course-calib-101/challenge-calibrations/ch-1/reviews');

    it('el 409 del backend CALIBRATION_CHALLENGE_NOT_ELIGIBLE no es un error: el desafío todavía no tiene subcalibración', async () => {
      const done = firstValueFrom(store.loadChallengeOverlay('course-calib-101', 'ch-1'), { defaultValue: null });
      controller.expectOne(overlayUrl).flush(
        { status: 409, code: 'CALIBRATION_CHALLENGE_NOT_ELIGIBLE' },
        { status: 409, statusText: 'Conflict' }
      );
      await done;

      expect(store.overlayMissing()).toBe(true);
      expect(store.overlay()).toBeNull();
      expect(store.error()).toBeNull();
      expect(store.loading()).toBe(false);
    });

    it('un 404 (como responden los mocks) también significa que todavía no existe', async () => {
      const done = firstValueFrom(store.loadChallengeOverlay('course-calib-101', 'ch-1'), { defaultValue: null });
      controller.expectOne(overlayUrl).flush(null, { status: 404, statusText: 'Not Found' });
      await done;

      expect(store.overlayMissing()).toBe(true);
      expect(store.error()).toBeNull();
    });

    it('un 409 con otro código es un conflicto real y sí se informa', async () => {
      const done = firstValueFrom(store.loadChallengeOverlay('course-calib-101', 'ch-1')).catch(() => null);
      controller.expectOne(overlayUrl).flush(
        { status: 409, code: 'CALIBRATION_REBASE_CONFLICT' },
        { status: 409, statusText: 'Conflict' }
      );
      await done;

      expect(store.overlayMissing()).toBe(false);
      expect(store.error()?.status).toBe(409);
    });

    it('un error real sí se informa, en español y sin la URL interna', async () => {
      const done = firstValueFrom(store.loadChallengeOverlay('course-calib-101', 'ch-1')).catch(() => null);
      controller.expectOne(overlayUrl).flush('boom', { status: 500, statusText: 'Server Error' });
      await done;

      expect(store.overlayMissing()).toBe(false);
      expect(store.error()?.status).toBe(500);
      expect(store.error()?.detail).toBe('El servicio tuvo un error temporal. Reintentá en unos instantes.');
      expect(store.error()?.detail).not.toContain('http');
    });

    it('conserva el código y el requestId del ProblemDetail al informar el error', async () => {
      const done = firstValueFrom(store.loadChallengeOverlay('course-calib-101', 'ch-1')).catch(() => null);
      controller.expectOne(overlayUrl).flush(
        { detail: 'Algo falló', code: 'CALIBRATION_ERROR', requestId: 'req-1' },
        { status: 500, statusText: 'Server Error' }
      );
      await done;

      expect(store.error()?.code).toBe('CALIBRATION_ERROR');
      expect(store.error()?.requestId).toBe('req-1');
    });

    it('un error que no es HTTP no se considera una subcalibración faltante', () => {
      expect(isOverlayMissing(new Error('boom'))).toBe(false);
      expect(isOverlayMissing({ status: 404 })).toBe(false);
    });

    it('al cargar bien guarda la subcalibración y limpia el aviso de inexistente', async () => {
      const first = firstValueFrom(store.loadChallengeOverlay('course-calib-101', 'ch-1'), { defaultValue: null });
      controller.expectOne(overlayUrl).flush(null, { status: 404, statusText: 'Not Found' });
      await first;
      expect(store.overlayMissing()).toBe(true);

      const second = firstValueFrom(store.loadChallengeOverlay('course-calib-101', 'ch-1'));
      expect(store.overlayMissing()).toBe(false);
      controller.expectOne(overlayUrl).flush(overlay);
      await second;

      expect(store.overlay()).toEqual(overlay);
    });

    it('crear la subcalibración envía el desafío y la calibración base, y deja de estar "inexistente"', async () => {
      const missing = firstValueFrom(store.loadChallengeOverlay('course-calib-101', 'ch-1'), { defaultValue: null });
      controller.expectOne(overlayUrl).flush(null, { status: 404, statusText: 'Not Found' });
      await missing;

      const created = firstValueFrom(store.createChallengeOverlay('course-calib-101', 'ch-1', 'run-9'));
      const request = controller.expectOne((r) => r.url.endsWith('/courses/course-calib-101/challenge-calibrations') && r.method === 'POST');
      expect(request.request.body).toEqual({ challengeId: 'ch-1', baselineRunId: 'run-9' });
      request.flush(overlay);
      await created;

      expect(store.overlay()).toEqual(overlay);
      expect(store.overlayMissing()).toBe(false);
    });
  });

  describe('friendlyStatusMessage', () => {
    it.each([
      [0, 'No se pudo conectar'],
      [400, 'La solicitud no es válida'],
      [422, 'La solicitud no es válida'],
      [403, 'no tiene permiso'],
      [404, 'No se encontró'],
      [409, 'chocó con otro cambio'],
      [503, 'error temporal'],
      [418, 'No se pudo completar']
    ])('para %i dice algo entendible', (status, fragment) => {
      expect(friendlyStatusMessage(status)).toContain(fragment);
    });
  });
});
