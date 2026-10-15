import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router } from '@angular/router';
import { signal } from '@angular/core';
import { GenericTable } from '@2026-p4-fe/ui';
import { of, throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { LabSessionService } from '../../../core/lab-session/lab-session.service';
import { AdminCalibrationApiService } from '../data-access/admin-calibration-api.service';
import type {
  AdminDraftMetadata,
  CalibrationAuditItem,
  CalibrationVerificationPolicy,
  GatewayCallRecord,
  GatewayUsageReport,
  InstitutionalCalibrationRun,
  InstitutionalRunDetail
} from '../models/admin-calibration.models';
import { AdminCalibrationPageComponent } from './admin-calibration-page.component';

const RUN: InstitutionalCalibrationRun = {
  id: 'run-1',
  stage: 'EVALUATING',
  state: 'RUNNING',
  progress: 40,
  maeFinal: 1.2,
  maxIndividualError: 3.4,
  createdAt: '2026-01-01T00:00:00Z'
};

const DETAIL: InstitutionalRunDetail = {
  run: RUN,
  dimensionErrors: { claridad: 0.3, exactitud: 0.7 }
};

const POLICY: CalibrationVerificationPolicy = {
  policyId: 'pol-1',
  courseCohortId: 'course-1',
  enabled: true,
  intervalSeconds: 3600,
  updatedAt: '2026-01-01T00:00:00Z'
};

const DRAFT: AdminDraftMetadata = {
  draftId: 'draft-1',
  courseId: 'course-1',
  challengeId: null,
  targetType: 'RUBRIC',
  revision: 3,
  state: 'DRAFT',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-02T00:00:00Z'
};

const AUDIT: CalibrationAuditItem = {
  eventId: 'evt-1',
  courseId: 'course-1',
  challengeId: null,
  calibrationRunId: null,
  actorId: 'user-1',
  actorRole: 'ADMIN',
  action: 'CALIBRATION_RUN_STARTED',
  reasonCode: 'AUDIT',
  requestId: 'req-1',
  traceparent: null,
  details: {},
  occurredAt: '2026-01-01T00:00:00Z'
};

const USAGE: GatewayUsageReport = {
  byFunction: [
    { function: 'EVALUATOR', calls: 10, errors: 0, inputTokens: 1000, outputTokens: 200, costUsd: 0.05, avgLatencyMs: 350 }
  ],
  budgets: [
    { function: 'EVALUATOR', period: '2026-01-01', calls: 10, costUsd: 0.05, limit: { maxCalls: 100, maxCostUsd: 5 } }
  ]
};

const CALL: GatewayCallRecord = {
  at: '2026-01-01T00:00:00Z',
  function: 'EVALUATOR',
  provider: 'openai',
  model: 'gpt-4o',
  latencyMs: 320,
  outcome: 'OK',
  inputTokens: 500,
  outputTokens: 100,
  costUsd: 0.02,
  attempts: 1
};

function error(status: number): HttpErrorResponse {
  return new HttpErrorResponse({ status, error: { detail: `fallo ${status}` } });
}

describe('AdminCalibrationPageComponent', () => {
  let api: {
    [K in keyof AdminCalibrationApiService]: ReturnType<typeof vi.fn>;
  };
  let persona: ReturnType<typeof signal<{ id: string; label: string; roles: readonly string[] } | null>>;
  let router: { navigate: ReturnType<typeof vi.fn> };

  beforeEach(() => {
    api = {
      listAdminDrafts: vi.fn().mockReturnValue(of({ items: [], page: 0, size: 20, totalElements: 0 })),
      getAdminDraft: vi.fn().mockReturnValue(of(DRAFT)),
      listAuditEvents: vi.fn().mockReturnValue(of({ items: [], page: 0, size: 20, totalElements: 0 })),
      getInstitutionalProfile: vi.fn().mockReturnValue(of({ goldenSetVersionId: 'gs-1', rubricVersionId: 'rub-1' })),
      configureInstitutionalProfile: vi.fn().mockReturnValue(of(undefined)),
      listInstitutionalRuns: vi.fn().mockReturnValue(of([RUN])),
      createInstitutionalRun: vi.fn().mockReturnValue(of(RUN)),
      getInstitutionalRun: vi.fn().mockReturnValue(of(DETAIL)),
      getVerificationPolicy: vi.fn().mockReturnValue(of(POLICY)),
      updateVerificationPolicy: vi.fn().mockReturnValue(of(POLICY)),
      getGatewayUsage: vi.fn().mockReturnValue(of(USAGE)),
      getGatewayCalls: vi.fn().mockReturnValue(of([CALL])),
      listGatewayBudgetPolicies: vi.fn().mockReturnValue(of([])),
      updateGatewayBudgetPolicy: vi.fn().mockReturnValue(of({
        policyId: 'p-1', functionKey: 'EVALUATOR', periodKind: 'UTC_DAY', maxCalls: 1, maxTokens: 1,
        maxCostUsd: 1, effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null, changedByUserId: null, reason: 'r'
      }))
    } as unknown as typeof api;
    persona = signal({ id: 'admin', label: 'Admin', roles: ['ADMIN'] });
    router = { navigate: vi.fn().mockResolvedValue(true) };

    TestBed.configureTestingModule({
      imports: [AdminCalibrationPageComponent],
      providers: [
        { provide: AdminCalibrationApiService, useValue: api },
        { provide: LabSessionService, useValue: { persona } },
        { provide: Router, useValue: router }
      ]
    });
  });

  afterEach(() => TestBed.resetTestingModule());

  function create(): ComponentFixture<AdminCalibrationPageComponent> {
    const fixture = TestBed.createComponent(AdminCalibrationPageComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('carga el perfil y las corridas institucionales al iniciar', () => {
    const fixture = create();
    expect(api.getInstitutionalProfile).toHaveBeenCalled();
    expect(api.listInstitutionalRuns).toHaveBeenCalled();
    expect(fixture.componentInstance.profile()).toEqual({ goldenSetVersionId: 'gs-1', rubricVersionId: 'rub-1' });
    expect(fixture.componentInstance.profileGoldenSetId()).toBe('gs-1');
    expect(fixture.componentInstance.runs()).toEqual([RUN]);
  });

  it('mapea corridas a filas y traduce estados a tonos', () => {
    const fixture = create();
    expect(fixture.componentInstance.runRows()).toEqual([
      { id: 'run-1', state: 'RUNNING', progress: '40%', mae: 1.2, maxError: 3.4, createdAt: '2026-01-01T00:00:00Z' }
    ]);

    const tone = fixture.componentInstance.stateTone.bind(fixture.componentInstance);
    expect(tone('COMPLETED')).toBe('success');
    expect(tone('ACTIVE')).toBe('success');
    expect(tone('PUBLISHED')).toBe('success');
    expect(tone('RUNNING')).toBe('primary');
    expect(tone('PENDING')).toBe('primary');
    expect(tone('IN_PROGRESS')).toBe('primary');
    expect(tone('FAILED')).toBe('danger');
    expect(tone('ERROR')).toBe('danger');
    expect(tone('REJECTED')).toBe('danger');
    expect(tone('DRAFT')).toBe('gold');
    expect(tone('OTRO')).toBe('neutral');
  });

  it('no deja entrar a las pestañas de gateway ni presupuesto sin rol ADMIN', () => {
    persona.set({ id: 'profe', label: 'Profesor', roles: ['PROFESSOR'] });
    const fixture = create();
    expect(fixture.componentInstance.isAdmin()).toBe(false);
    expect(fixture.nativeElement.textContent).not.toContain('Gateway Usage');

    fixture.componentInstance.setTab('gateway');
    fixture.componentInstance.setTab('budget');
    expect(fixture.componentInstance.activeTab()).toBe('institutional');
    expect(api.getGatewayUsage).not.toHaveBeenCalled();
  });

  it('permite al ADMIN ver gateway y presupuesto', () => {
    const fixture = create();
    expect(fixture.componentInstance.isAdmin()).toBe(true);
    expect(fixture.nativeElement.textContent).toContain('Gateway Usage');

    fixture.componentInstance.setTab('gateway');
    fixture.detectChanges();
    expect(api.getGatewayUsage).toHaveBeenCalled();
    expect(fixture.componentInstance.activeTab()).toBe('gateway');

    fixture.componentInstance.setTab('budget');
    fixture.detectChanges();
    expect(fixture.componentInstance.activeTab()).toBe('budget');
    expect(fixture.nativeElement.querySelector('wb-gateway-budget-policy-panel')).toBeTruthy();
  });

  it('muestra los callouts de error y éxito', () => {
    const fixture = create();
    fixture.componentInstance.errorMessage.set('algo falló');
    fixture.componentInstance.successMessage.set('todo bien');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('algo falló');
    expect(fixture.nativeElement.textContent).toContain('todo bien');
  });

  it('configura el perfil institucional en éxito y en error', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.profileGoldenSetId.set('gs-new');
    component.profileRubricId.set('rub-new');

    component.onConfigureProfile();
    expect(api.configureInstitutionalProfile).toHaveBeenCalledWith({
      golden_set_version_id: 'gs-new',
      rubric_version_id: 'rub-new'
    });
    expect(component.successMessage()).toContain('Perfil institucional actualizado');

    api.configureInstitutionalProfile.mockReturnValueOnce(throwError(() => error(500)));
    component.onConfigureProfile();
    expect(component.errorMessage()).toContain('fallo 500');
    expect(component.configuringProfile()).toBe(false);

    component.profileGoldenSetId.set('');
    const callsBefore = api.configureInstitutionalProfile.mock.calls.length;
    component.onConfigureProfile();
    expect(api.configureInstitutionalProfile).toHaveBeenCalledTimes(callsBefore);
  });

  it('inicia una corrida institucional en éxito y en error', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.onStartInstitutionalRun();
    expect(api.createInstitutionalRun).toHaveBeenCalled();
    expect(component.successMessage()).toContain('Corrida institucional iniciada');

    api.createInstitutionalRun.mockReturnValueOnce(throwError(() => error(503)));
    component.onStartInstitutionalRun();
    expect(component.errorMessage()).toContain('fallo 503');
    expect(component.startingRun()).toBe(false);
  });

  it('abre y cierra el detalle de una corrida institucional', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.onViewRunDetail('run-1');
    fixture.detectChanges();
    expect(component.selectedRunDetail()).toEqual(DETAIL);
    expect(fixture.nativeElement.textContent).toContain('Errores por Dimensión');

    component.closeRunDetail();
    expect(component.selectedRunDetail()).toBeNull();

    api.getInstitutionalRun.mockReturnValueOnce(throwError(() => error(404)));
    component.onViewRunDetail('run-x');
    expect(component.errorMessage()).toContain('fallo 404');
  });

  it('carga la política de verificación en éxito y error', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.onLoadPolicy();
    expect(api.getVerificationPolicy).not.toHaveBeenCalled();

    component.policyCourseId.set('course-1');
    component.onLoadPolicy();
    expect(component.policy()).toEqual(POLICY);
    expect(component.policyEnabled()).toBe(true);
    expect(component.policyInterval()).toBe(3600);

    api.getVerificationPolicy.mockReturnValueOnce(throwError(() => error(404)));
    component.onLoadPolicy();
    expect(component.policy()).toBeNull();
    expect(component.errorMessage()).toContain('fallo 404');
  });

  it('guarda la política exigiendo motivo al deshabilitarla y maneja el error', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.policyCourseId.set('course-1');

    component.policyEnabled.set(false);
    component.policyReason.set('');
    component.onSavePolicy();
    expect(component.errorMessage()).toContain('motivo');
    expect(api.updateVerificationPolicy).not.toHaveBeenCalled();

    component.policyReason.set('deshabilitada por auditoría');
    component.onSavePolicy();
    expect(api.updateVerificationPolicy).toHaveBeenCalledWith(
      { course_cohort_id: 'course-1', enabled: false, interval_seconds: 86400, reason: 'deshabilitada por auditoría' },
      expect.any(String)
    );
    expect(component.successMessage()).toContain('Política de verificación guardada');

    api.updateVerificationPolicy.mockReturnValueOnce(throwError(() => error(422)));
    component.policyEnabled.set(true);
    component.onSavePolicy();
    expect(component.errorMessage()).toContain('fallo 422');
    expect(component.savingPolicy()).toBe(false);
  });

  it('busca drafts exigiendo motivo y muestra los resultados', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.onSearchDrafts();
    expect(component.errorMessage()).toContain('motivo');
    expect(api.listAdminDrafts).not.toHaveBeenCalled();

    api.listAdminDrafts.mockReturnValueOnce(of({ items: [DRAFT], page: 0, size: 20, totalElements: 1 }));
    component.draftReason.set('auditoría');
    component.onSearchDrafts();
    expect(component.drafts()).toEqual([DRAFT]);
    expect(component.draftTotal()).toBe(1);
    expect(component.draftRows()).toEqual([
      { draftId: 'draft-1', courseId: 'course-1', targetType: 'RUBRIC', revision: 3, state: 'DRAFT', updatedAt: '2026-01-02T00:00:00Z' }
    ]);

    api.listAdminDrafts.mockReturnValueOnce(throwError(() => error(500)));
    component.onSearchDrafts(1);
    expect(component.errorMessage()).toContain('fallo 500');
  });

  it('abre el detalle del draft solo con motivo y maneja el error', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.onViewDraftMetadata('draft-1');
    expect(api.getAdminDraft).not.toHaveBeenCalled();

    component.draftReason.set('auditoría');
    component.onViewDraftMetadata('draft-1');
    expect(component.selectedDraft()).toEqual(DRAFT);

    component.closeDraftDetail();
    expect(component.selectedDraft()).toBeNull();

    api.getAdminDraft.mockReturnValueOnce(throwError(() => error(403)));
    component.onViewDraftMetadata('draft-1');
    expect(component.errorMessage()).toContain('fallo 403');
  });

  it('busca eventos de auditoría con y sin filtro de acción', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.onSearchAudit();
    expect(component.errorMessage()).toContain('motivo');
    expect(api.listAuditEvents).not.toHaveBeenCalled();

    api.listAuditEvents.mockReturnValueOnce(of({ items: [AUDIT], page: 0, size: 20, totalElements: 1 }));
    component.auditReason.set('audit');
    component.auditAction.set('CALIBRATION_RUN_STARTED');
    component.onSearchAudit();
    expect(api.listAuditEvents).toHaveBeenCalledWith(expect.objectContaining({ reason: 'audit', action: 'CALIBRATION_RUN_STARTED' }));
    expect(component.auditRows()).toEqual([
      {
        eventId: 'evt-1', action: 'CALIBRATION_RUN_STARTED', actorId: 'user-1', actorRole: 'ADMIN',
        requestId: 'req-1', occurredAt: '2026-01-01T00:00:00Z'
      }
    ]);

    api.listAuditEvents.mockReturnValueOnce(throwError(() => error(500)));
    component.auditAction.set('');
    component.onSearchAudit();
    expect(component.errorMessage()).toContain('fallo 500');
  });

  it('carga los datos del gateway y resume presupuestos', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.loadGatewayData();
    expect(component.gatewayUsage()).toEqual(USAGE);
    expect(component.gatewayUsageRows()[0]).toMatchObject({ function: 'EVALUATOR', calls: 10 });
    expect(component.budgetRows()[0]).toMatchObject({ function: 'EVALUATOR', maxCalls: 100, maxCost: 5 });
    expect(component.budgetSummary('EVALUATOR')).toContain('10 / 100');
    expect(component.budgetSummary('MODERATOR')).toBe('-');

    api.getGatewayUsage.mockReturnValueOnce(throwError(() => error(500)));
    api.getGatewayCalls.mockReturnValueOnce(throwError(() => error(503)));
    component.loadGatewayData();
    expect(component.loadingGateway()).toBe(false);
    expect(component.errorMessage()).toContain('fallo 500');
  });

  it('reporta un error del gateway aunque el resumen haya fallado primero', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.errorMessage.set(null);

    api.getGatewayUsage.mockReturnValueOnce(throwError(() => error(500)));
    api.getGatewayCalls.mockReturnValueOnce(throwError(() => error(503)));
    component.loadGatewayData();
    expect(component.errorMessage()).toContain('fallo 500');
  });

  it('maneja las acciones de tabla de corridas y drafts', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.onRunTableAction({ row: { id: 'run-1' } });
    expect(api.getInstitutionalRun).toHaveBeenCalledWith('run-1');

    component.draftReason.set('auditoría');
    component.onDraftTableAction({ row: { draftId: 'draft-1' } });
    expect(api.getAdminDraft).toHaveBeenCalledWith('draft-1', 'auditoría');
  });

  it('renderiza la pestaña de política con la política cargada', () => {
    const fixture = create();
    fixture.componentInstance.setTab('policy');
    fixture.componentInstance.policyCourseId.set('course-1');
    fixture.componentInstance.onLoadPolicy();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('generic-checkbox')).toBeTruthy();
  });

  it('renderiza las pestañas de drafts y auditoría con datos', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.setTab('drafts');
    api.listAdminDrafts.mockReturnValueOnce(of({ items: [DRAFT], page: 0, size: 20, totalElements: 1 }));
    component.draftReason.set('auditoría');
    component.onSearchDrafts();
    component.onViewDraftMetadata('draft-1');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Metadata de Draft');

    component.setTab('audit');
    api.listAuditEvents.mockReturnValueOnce(of({ items: [AUDIT], page: 0, size: 20, totalElements: 1 }));
    component.auditReason.set('audit');
    component.onSearchAudit();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Total de eventos encontrados');
  });

  it('renderiza el detalle de corrida sin errores por dimensión', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    api.getInstitutionalRun.mockReturnValueOnce(of({ run: RUN, dimensionErrors: null } as unknown as InstitutionalRunDetail));
    component.onViewRunDetail('run-1');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Sin errores por dimensión disponibles');
  });

  it('renderiza la pestaña de gateway con métricas, presupuestos y llamadas', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.setTab('gateway');
    component.loadGatewayData();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Observabilidad del AI Gateway');
    expect(fixture.nativeElement.textContent).toContain('Estado de Cuotas Diarias');
  });

  it('vuelve a la administración de modelos', () => {
    create().componentInstance.goBack();
    expect(router.navigate).toHaveBeenCalledWith(['/models']);
  });

  it('navega por todas las pestañas desde la barra de navegación', () => {
    const fixture = create();
    const clickNav = (label: string) => {
      const buttons = Array.from(fixture.nativeElement.querySelectorAll('nav.admin-tabs generic-button')) as HTMLElement[];
      const target = buttons.find((button) => (button.textContent ?? '').includes(label));
      expect(target, `nav "${label}"`).toBeTruthy();
      (target!.querySelector('button') ?? target!).click();
      fixture.detectChanges();
    };

    clickNav('Política de Verificación');
    expect(fixture.componentInstance.activeTab()).toBe('policy');
    clickNav('Drafts Globales');
    expect(fixture.componentInstance.activeTab()).toBe('drafts');
    clickNav('Auditoría de Eventos');
    expect(fixture.componentInstance.activeTab()).toBe('audit');
    clickNav('Gateway Usage');
    expect(fixture.componentInstance.activeTab()).toBe('gateway');
    clickNav('Presupuesto del gateway');
    expect(fixture.componentInstance.activeTab()).toBe('budget');
    clickNav('Calibración Institucional');
    expect(fixture.componentInstance.activeTab()).toBe('institutional');
  });

  it('interactúa con el formulario institucional desde la UI', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const inputs = fixture.nativeElement.querySelectorAll('generic-input input') as NodeListOf<HTMLInputElement>;
    inputs[0].value = 'gs-ui';
    inputs[0].dispatchEvent(new Event('input'));
    inputs[1].value = 'rub-ui';
    inputs[1].dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(component.profileGoldenSetId()).toBe('gs-ui');
    expect(component.profileRubricId()).toBe('rub-ui');

    const buttons = Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[];
    (buttons.find((b) => (b.textContent ?? '').includes('Guardar Perfil'))!.querySelector('button')!).click();
    fixture.detectChanges();
    expect(api.configureInstitutionalProfile).toHaveBeenCalled();

    const runButton = buttons.find((b) => (b.textContent ?? '').includes('Iniciar Corrida Institucional'));
    (runButton!.querySelector('button') ?? runButton!).click();
    fixture.detectChanges();
    expect(api.createInstitutionalRun).toHaveBeenCalled();

    const table = fixture.debugElement.query(By.directive(GenericTable)).componentInstance as GenericTable;
    table.actionClick.emit({ row: { id: 'run-1' }, action: { id: 'run-detail', label: 'Detalle' } });
    fixture.detectChanges();
    expect(component.selectedRunDetail()).toEqual(DETAIL);
  });

  it('interactúa con la pestaña de política desde la UI', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.setTab('policy');
    fixture.detectChanges();

    const courseInput = fixture.nativeElement.querySelector('generic-input input') as HTMLInputElement;
    courseInput.value = 'course-ui';
    courseInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const consultButton = (Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[]).find((b) => (b.textContent ?? '').includes('Consultar Política')) as HTMLElement;
    (consultButton.querySelector('button')!).click();
    fixture.detectChanges();
    expect(component.policy()).toEqual(POLICY);

    const checkbox = fixture.nativeElement.querySelector('generic-checkbox input') as HTMLInputElement;
    checkbox.dispatchEvent(new Event('change'));
    fixture.detectChanges();

    const intervalInput = fixture.nativeElement.querySelector('generic-input input[type="number"]') as HTMLInputElement;
    intervalInput.value = '7200';
    intervalInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(component.policyInterval()).toBe(7200);

    const reasonInput = fixture.nativeElement.querySelector('input[placeholder="Motivo documentado para auditoría"]') as HTMLInputElement;
    reasonInput.value = 'motivo ui';
    reasonInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const saveButton = (Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[]).find((b) => (b.textContent ?? '').includes('Actualizar Política')) as HTMLElement;
    (saveButton.querySelector('button')!).click();
    fixture.detectChanges();
    expect(api.updateVerificationPolicy).toHaveBeenCalled();
  });

  it('interactúa con las pestañas de drafts y auditoría desde la UI', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.setTab('drafts');
    fixture.detectChanges();
    const draftInput = fixture.nativeElement.querySelector('generic-input input') as HTMLInputElement;
    draftInput.value = 'auditoría ui';
    draftInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    api.listAdminDrafts.mockReturnValue(of({ items: [DRAFT], page: 0, size: 20, totalElements: 1 }));
    const searchDrafts = (Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[]).find((b) => (b.textContent ?? '').includes('Buscar Drafts')) as HTMLElement;
    (searchDrafts.querySelector('button')!).click();
    fixture.detectChanges();

    const table = fixture.debugElement.query(By.directive(GenericTable)).componentInstance as GenericTable;
    table.actionClick.emit({ row: { draftId: 'draft-1' }, action: { id: 'draft-info', label: 'Info' } });
    fixture.detectChanges();
    expect(component.selectedDraft()).toEqual(DRAFT);

    component.setTab('audit');
    api.listAuditEvents.mockReturnValue(of({ items: [AUDIT], page: 0, size: 20, totalElements: 1 }));
    fixture.detectChanges();
    const auditInputs = fixture.nativeElement.querySelectorAll('generic-input input') as NodeListOf<HTMLInputElement>;
    auditInputs[0].value = 'audit ui';
    auditInputs[0].dispatchEvent(new Event('input'));
    auditInputs[1].value = 'ACTION';
    auditInputs[1].dispatchEvent(new Event('input'));
    fixture.detectChanges();
    const searchAudit = (Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[]).find((b) => (b.textContent ?? '').includes('Consultar Auditoría')) as HTMLElement;
    (searchAudit.querySelector('button')!).click();
    fixture.detectChanges();
    expect(api.listAuditEvents).toHaveBeenCalledWith(expect.objectContaining({ action: 'ACTION' }));
  });

  it('refresca el gateway desde la UI y muestra métricas con errores', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.setTab('gateway');
    fixture.detectChanges();

    const refresh = (Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[]).find((b) => (b.textContent ?? '').includes('Refrescar')) as HTMLElement;
    (refresh.querySelector('button')!).click();
    fixture.detectChanges();
    expect(api.getGatewayUsage).toHaveBeenCalled();
  });

  it('muestra los estados de guardado, carga y arranque en las etiquetas de los botones', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.profileGoldenSetId.set('gs');
    component.profileRubricId.set('rub');
    component.configuringProfile.set(true);
    component.startingRun.set(true);
    fixture.detectChanges();
    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Guardando...');
    expect(text).toContain('Iniciando Corrida...');
    component.policyCourseId.set('course-1');
    component.policy.set(POLICY);
    component.savingPolicy.set(true);
    component.setTab('policy');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Guardando...');

    component.setTab('gateway');
    component.loadingGateway.set(true);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Actualizando...');
  });

  it('mapea filas con valores nulos a guiones', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    api.listInstitutionalRuns.mockReturnValue(of([{ ...RUN, maeFinal: null, maxIndividualError: null }]));
    component.loadInstitutionalData();
    expect(component.runRows()[0]).toMatchObject({ mae: '-', maxError: '-' });

    component.gatewayUsage.set({ byFunction: undefined, budgets: undefined } as unknown as GatewayUsageReport);
    expect(component.gatewayUsageRows()).toEqual([]);
    expect(component.budgetRows()).toEqual([]);
  });

  it('no arranca corridas ni guarda políticas mientras hay una operación en curso', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.startingRun.set(true);
    component.onStartInstitutionalRun();
    expect(api.createInstitutionalRun).not.toHaveBeenCalled();

    component.savingPolicy.set(true);
    component.policyCourseId.set('course-1');
    component.onSavePolicy();
    expect(api.updateVerificationPolicy).not.toHaveBeenCalled();

    component.savingPolicy.set(false);
    component.policyCourseId.set('');
    component.onSavePolicy();
    expect(api.updateVerificationPolicy).not.toHaveBeenCalled();

    component.policyCourseId.set('course-1');
    component.policyEnabled.set(true);
    component.policyReason.set('');
    component.onSavePolicy();
    expect(api.updateVerificationPolicy).toHaveBeenCalledWith(
      { course_cohort_id: 'course-1', enabled: true, interval_seconds: 86400 },
      expect.any(String)
    );
  });

  it('reporta el fallo de las llamadas recientes del gateway cuando el resumen funcionó', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    api.getGatewayCalls.mockReturnValueOnce(throwError(() => error(503)));
    component.loadGatewayData();
    expect(component.errorMessage()).toContain('fallo 503');
    expect(component.loadingGateway()).toBe(false);
  });

  it('usa el mensaje por defecto cuando el error de carga no es un HttpErrorResponse', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    api.listInstitutionalRuns.mockReturnValueOnce(throwError(() => new Error('boom')));
    component.loadInstitutionalData();
    expect(component.errorMessage()).toBe('No se pudieron cargar las corridas institucionales.');
  });

  it('trata a un usuario anónimo como no administrador', () => {
    persona.set(null);
    const fixture = create();
    expect(fixture.componentInstance.isAdmin()).toBe(false);
  });

  it('limpia el perfil cuando falla su carga pero mantiene las corridas', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    api.getInstitutionalProfile.mockReturnValueOnce(throwError(() => error(500)));
    component.loadInstitutionalData();
    expect(component.profile()).toBeNull();
    expect(component.runs()).toEqual([RUN]);
  });
});
