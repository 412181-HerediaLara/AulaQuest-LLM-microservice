import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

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

describe('CalibrationApiService', () => {
  let service: CalibrationApiService;
  let controller: HttpTestingController;

  const mockRun: CalibrationRun = {
    id: 'run-1',
    courseId: 'course-1',
    rubricVersionId: 'rub-1',
    goldenSetVersionId: 'gs-1',
    state: 'RUNNING',
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z'
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), CalibrationApiService]
    });
    service = TestBed.inject(CalibrationApiService);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
  });

  it('1. startCalibration realiza POST a /courses/{courseId}/calibrations con Idempotency-Key', () => {
    const payload: StartCalibrationRequest = {
      rubricVersionId: 'rub-1',
      goldenSetVersionId: 'gs-1'
    };

    let result: CalibrationRun | undefined;
    service.startCalibration('course-1', payload, 'idem-start-1').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/courses/course-1/calibrations'));
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.get('Idempotency-Key')).toBe('idem-start-1');
    expect(req.request.body).toEqual(payload);
    req.flush(mockRun);

    expect(result).toEqual(mockRun);
  });

  it('2. listCalibrations realiza GET a /courses/{courseId}/calibrations', () => {
    let result: readonly CalibrationRun[] | undefined;
    service.listCalibrations('course-1').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/courses/course-1/calibrations'));
    expect(req.request.method).toBe('GET');
    req.flush({ items: [mockRun] });

    expect(result).toEqual([mockRun]);
  });

  it('3. getCalibrationHistory realiza GET con paginación', () => {
    const mockHistoryPage: CalibrationHistoryPage = {
      items: [mockRun],
      page: 1,
      size: 10,
      totalElements: 1
    };

    let result: CalibrationHistoryPage | undefined;
    service.getCalibrationHistory('course-1', 1, 10).subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/calibration-history') &&
      r.params.get('page') === '1' &&
      r.params.get('size') === '10'
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockHistoryPage);

    expect(result).toEqual(mockHistoryPage);
  });

  it('4. getCalibrationRun y getCalibrationMetrics obtienen detalle y métricas crudas', () => {
    let runRes: CalibrationRun | undefined;
    service.getCalibrationRun('course-1', 'run-1').subscribe((res) => {
      runRes = res;
    });

    const reqRun = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/calibrations/run-1')
    );
    expect(reqRun.request.method).toBe('GET');
    reqRun.flush(mockRun);
    expect(runRes).toEqual(mockRun);

    const mockMetrics: RawCalibrationMetrics = {
      runId: 'run-1',
      metrics: [
        {
          caseId: 'case-1',
          subcriterionId: 'dim1',
          humanScore: 80,
          modelScore: 82,
          absoluteError: 2,
          threshold: 5
        }
      ]
    };
    let metricsRes: RawCalibrationMetrics | undefined;
    service.getCalibrationMetrics('course-1', 'run-1').subscribe((res) => {
      metricsRes = res;
    });

    const reqMetrics = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/calibrations/run-1/metrics')
    );
    expect(reqMetrics.request.method).toBe('GET');
    reqMetrics.flush(mockMetrics);
    expect(metricsRes).toEqual(mockMetrics);
  });

  it('5. getStabilityGroups obtiene grupos de estabilidad', () => {
    const mockGroups: readonly StabilityGroup[] = [
      {
        groupKey: 'grp-1',
        maeSpread: 0.5,
        runs: [mockRun]
      }
    ];

    let result: readonly StabilityGroup[] | undefined;
    service.getStabilityGroups('course-1').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/calibrations/stability-groups')
    );
    expect(req.request.method).toBe('GET');
    req.flush({ items: mockGroups });

    expect(result).toEqual(mockGroups);
  });

  it('6. getActivationPreview y activateCalibration gestionan activación', () => {
    const mockPreview: ActivationPreview = {
      previewToken: 'tok-123',
      migrableChallengeIds: ['ch-1'],
      lockedChallengeIds: []
    };

    let previewRes: ActivationPreview | undefined;
    service.getActivationPreview('course-1', 'run-1').subscribe((res) => {
      previewRes = res;
    });

    const reqPreview = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/calibrations/run-1/activate-preview')
    );
    expect(reqPreview.request.method).toBe('POST');
    expect(reqPreview.request.body).toEqual({});
    reqPreview.flush(mockPreview);
    expect(previewRes).toEqual(mockPreview);

    const activateBody: ActivateCalibrationRequest = {
      previewToken: 'tok-123',
      challengeIds: ['ch-1']
    };
    const activeCal: ActiveCalibration = {
      courseId: 'course-1',
      calibrationRunId: 'run-1',
      activatedAt: '2026-01-01T00:00:00Z'
    };

    let activeRes: ActiveCalibration | undefined;
    service.activateCalibration('course-1', 'run-1', activateBody).subscribe((res) => {
      activeRes = res;
    });

    const reqAct = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/calibrations/run-1/activate')
    );
    expect(reqAct.request.method).toBe('POST');
    expect(reqAct.request.body).toEqual(activateBody);
    reqAct.flush(activeCal);
    expect(activeRes).toEqual(activeCal);
  });

  it('7. getActiveCalibration devuelve null en 404 y propaga otros errores', () => {
    let activeResult: ActiveCalibration | null | undefined;
    service.getActiveCalibration('course-1').subscribe((res) => {
      activeResult = res;
    });

    const req404 = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/active-calibration')
    );
    expect(req404.request.method).toBe('GET');
    req404.flush('Not found', { status: 404, statusText: 'Not Found' });
    expect(activeResult).toBeNull();

    let errorThrown: unknown;
    service.getActiveCalibration('course-1').subscribe({
      error: (err) => {
        errorThrown = err;
      }
    });
    const req500 = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/active-calibration')
    );
    req500.flush('Server Error', { status: 500, statusText: 'Internal Server Error' });
    expect(errorThrown).toBeDefined();
  });

  it('getCourseChallenges pide la lista de desafíos del curso sin filtrar por estado', () => {
    const challenges: readonly CourseChallenge[] = [
      { id: 'ch-1', title: 'Publicado', status: 'PUBLISHED' },
      { id: 'ch-2', title: 'Borrador', status: 'DRAFT' }
    ];

    let result: readonly CourseChallenge[] | undefined;
    service.getCourseChallenges('course-1').subscribe((res) => {
      result = res;
    });
    const req = controller.expectOne((r) => r.url.endsWith('/courses/course-1/challenges'));
    expect(req.request.method).toBe('GET');
    expect(req.request.params.keys()).toEqual([]);
    req.flush({ items: challenges });

    expect(result).toEqual(challenges);
  });

  it('8. getChallengeAssignments y getPendingEvaluations consultan estado', () => {
    const mockAssignment: ChallengeAssignment = {
      challengeId: 'ch-1',
      calibrationRunId: 'run-1'
    };
    const mockPending: PendingEvaluation = {
      id: 'pe-1',
      attemptId: 'att-1',
      assignmentId: 'asg-1',
      calibrationRunId: 'run-1',
      state: 'PENDING',
      reason: 'RECALIBRATION',
      queuedAt: '2026-01-01'
    };

    let asgRes: readonly ChallengeAssignment[] | undefined;
    service.getChallengeAssignments('course-1').subscribe((res) => {
      asgRes = res;
    });
    const reqAsg = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/challenge-calibration-assignments')
    );
    reqAsg.flush({ items: [mockAssignment] });
    expect(asgRes).toEqual([mockAssignment]);

    let pendRes: readonly PendingEvaluation[] | undefined;
    service.getPendingEvaluations('course-1').subscribe((res) => {
      pendRes = res;
    });
    const reqPend = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/pending-evaluations')
    );
    reqPend.flush({ items: [mockPending] });
    expect(pendRes).toEqual([mockPending]);
  });

  it('9. getChallengeOverlay, saveChallengeDraft, rebaseChallenge y getReviews manejan jerarquía', () => {
    const mockOverlay: ChallengeOverlay = {
      challengeId: 'ch-1',
      courseId: 'course-1',
      baselineRunId: 'run-1',
      revision: 1,
      state: 'READY',
      goldenSetMode: 'INHERITED'
    };

    let overlayRes: ChallengeOverlay | undefined;
    service.getChallengeOverlay('course-1', 'ch-1').subscribe((res) => {
      overlayRes = res;
    });
    // El backend no tiene GET /challenge-calibrations/{id}: la subcalibración se lee por /reviews.
    const reqOver = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/challenge-calibrations/ch-1/reviews')
    );
    reqOver.flush(mockOverlay);
    expect(overlayRes).toEqual(mockOverlay);

    const draftBody: ChallengeDraftRequest = { goldenSetVersionId: 'gs-2' };
    service.saveChallengeDraft('course-1', 'ch-1', draftBody).subscribe();
    const reqDraft = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/challenge-calibrations/ch-1/draft')
    );
    expect(reqDraft.request.method).toBe('PUT');
    expect(reqDraft.request.body).toEqual(draftBody);
    reqDraft.flush(mockOverlay);

    const rebaseBody: RebaseRequest = { baselineRunId: 'run-2', expectedRevision: 1 };
    const rebaseRes: RebaseResult = { status: 'APPLIED' };
    let rebaseResult: RebaseResult | undefined;
    service.rebaseChallenge('course-1', 'ch-1', rebaseBody).subscribe((res) => {
      rebaseResult = res;
    });
    const reqRebase = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/challenge-calibrations/ch-1/rebase')
    );
    expect(reqRebase.request.method).toBe('POST');
    expect(reqRebase.request.body).toEqual(rebaseBody);
    reqRebase.flush(rebaseRes);
    expect(rebaseResult).toEqual(rebaseRes);

    service.getReviews('course-1', 'ch-1').subscribe();
    const reqRev = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/challenge-calibrations/ch-1/reviews')
    );
    expect(reqRev.request.method).toBe('GET');
    reqRev.flush(mockOverlay);
  });
});
