import { DatePipe, DecimalPipe, KeyValuePipe } from '@angular/common';
import {
  GenericBadge,
  GenericButton,
  GenericCallout,
  GenericCard,
  GenericCheckbox,
  GenericInput,
  GenericTable,
  GenericTableCell,
  type GenericTableAction,
  type GenericTableColumn,
  type GenericTableRow,
  type Tone
} from '@2026-p4-fe/ui';

import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { LabSessionService } from '../../../core/lab-session/lab-session.service';

import { buildProblemDetail, humanMessageFor } from '../../../core/http/problem-detail.model';
import { generateUuidV4 } from '../../../core/util/uuid';
import { AdminCalibrationApiService } from '../data-access/admin-calibration-api.service';
import { GatewayBudgetPolicyPanelComponent } from '../ui/gateway-budget-policy-panel.component';
import type {
  AdminAuditQuery,
  AdminDraftMetadata,
  CalibrationAuditItem,
  CalibrationVerificationPolicy,
  GatewayCallRecord,
  GatewayUsageReport,
  InstitutionalCalibrationRun,
  InstitutionalProfile,
  InstitutionalRunDetail
} from '../models/admin-calibration.models';

type AdminTab = 'institutional' | 'policy' | 'drafts' | 'audit' | 'gateway' | 'budget';

@Component({
  selector: 'wb-admin-calibration-page',
  standalone: true,
  imports: [DatePipe, DecimalPipe, KeyValuePipe, GenericBadge, GenericButton, GenericCallout, GenericCard, GenericCheckbox, GenericInput, GenericTable, GenericTableCell, GatewayBudgetPolicyPanelComponent],
  templateUrl: './admin-calibration-page.component.html',
  styleUrl: './admin-calibration-page.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class AdminCalibrationPageComponent implements OnInit {
  private readonly router = inject(Router);
  private readonly adminApi = inject(AdminCalibrationApiService);
  private readonly labSession = inject(LabSessionService);
  readonly isAdmin = computed(() => this.labSession.persona()?.roles.includes('ADMIN') ?? false);

  readonly activeTab = signal<AdminTab>('institutional');

  // Loading & general error/feedback
  readonly loading = signal(false);
  readonly errorMessage = signal<string | null>(null);
  readonly successMessage = signal<string | null>(null);

  // Tab 1: Institutional Calibration
  readonly profile = signal<InstitutionalProfile | null>(null);
  readonly profileGoldenSetId = signal('');
  readonly profileRubricId = signal('');
  readonly runs = signal<readonly InstitutionalCalibrationRun[]>([]);
  readonly selectedRunDetail = signal<InstitutionalRunDetail | null>(null);
  readonly startingRun = signal(false);
  readonly configuringProfile = signal(false);

  // Tab 2: Verification Policy
  readonly policyCourseId = signal('');
  readonly policy = signal<CalibrationVerificationPolicy | null>(null);
  readonly policyEnabled = signal(true);
  readonly policyInterval = signal(86400);
  readonly policyReason = signal('');
  readonly savingPolicy = signal(false);

  // Tab 3: Admin Drafts
  readonly draftReason = signal('');
  readonly drafts = signal<readonly AdminDraftMetadata[]>([]);
  readonly selectedDraft = signal<AdminDraftMetadata | null>(null);
  readonly draftPage = signal(0);
  readonly draftTotal = signal(0);
  readonly draftStateFilter = signal('ALL');

  // Tab 4: Audit Events
  readonly auditReason = signal('');
  readonly auditAction = signal('');
  readonly auditEvents = signal<readonly CalibrationAuditItem[]>([]);
  readonly auditPage = signal(0);
  readonly auditTotal = signal(0);

  // Tab 5: Gateway Usage & Diagnostics
  readonly gatewayUsage = signal<GatewayUsageReport | null>(null);
  readonly gatewayCalls = signal<readonly GatewayCallRecord[]>([]);
  readonly loadingGateway = signal(false);
  readonly gatewayCallsLimit = signal(50);

  ngOnInit(): void {
    this.loadInstitutionalData();
  }

  setTab(tab: AdminTab): void {
    if ((tab === 'budget' || tab === 'gateway') && !this.isAdmin()) return;
    this.activeTab.set(tab);
    this.errorMessage.set(null);
    this.successMessage.set(null);
    if (tab === 'gateway') {
      this.loadGatewayData();
    }
  }

  // Institutional tab methods
  loadInstitutionalData(): void {
    this.loading.set(true);
    this.errorMessage.set(null);

    this.adminApi.getInstitutionalProfile().subscribe({
      next: (prof) => {
        this.profile.set(prof);
        this.profileGoldenSetId.set(prof.goldenSetVersionId);
        this.profileRubricId.set(prof.rubricVersionId);
      },
      error: () => {
        this.profile.set(null);
      }
    });

    this.adminApi.listInstitutionalRuns().subscribe({
      next: (runs) => {
        this.runs.set(runs);
        this.loading.set(false);
      },
      error: (err: unknown) => {
        this.errorMessage.set(this.humanize(err, 'No se pudieron cargar las corridas institucionales.'));
        this.loading.set(false);
      }
    });
  }

  onConfigureProfile(): void {
    const goldenSet = this.profileGoldenSetId().trim();
    const rubric = this.profileRubricId().trim();
    if (!goldenSet || !rubric || this.configuringProfile()) return;

    this.configuringProfile.set(true);
    this.errorMessage.set(null);
    this.successMessage.set(null);

    this.adminApi
      .configureInstitutionalProfile({
        golden_set_version_id: goldenSet,
        rubric_version_id: rubric
      })
      .subscribe({
        next: () => {
          this.successMessage.set('Perfil institucional actualizado exitosamente.');
          this.configuringProfile.set(false);
          this.loadInstitutionalData();
        },
        error: (err: unknown) => {
          this.errorMessage.set(this.humanize(err, 'Error al configurar el perfil institucional.'));
          this.configuringProfile.set(false);
        }
      });
  }

  onStartInstitutionalRun(): void {
    if (this.startingRun()) return;

    this.startingRun.set(true);
    this.errorMessage.set(null);
    this.successMessage.set(null);

    const idempotencyKey = generateUuidV4();
    this.adminApi.createInstitutionalRun(idempotencyKey).subscribe({
      next: (run) => {
        this.successMessage.set(`Corrida institucional iniciada (${run.id}).`);
        this.startingRun.set(false);
        this.loadInstitutionalData();
      },
      error: (err: unknown) => {
        this.errorMessage.set(this.humanize(err, 'Error al iniciar corrida institucional.'));
        this.startingRun.set(false);
      }
    });
  }

  onViewRunDetail(runId: string): void {
    this.loading.set(true);
    this.adminApi.getInstitutionalRun(runId).subscribe({
      next: (detail) => {
        this.selectedRunDetail.set(detail);
        this.loading.set(false);
      },
      error: (err: unknown) => {
        this.errorMessage.set(this.humanize(err, 'No se pudo obtener el detalle de la corrida.'));
        this.loading.set(false);
      }
    });
  }

  closeRunDetail(): void {
    this.selectedRunDetail.set(null);
  }

  // Verification policy methods
  onLoadPolicy(): void {
    const courseId = this.policyCourseId().trim();
    if (!courseId) return;

    this.loading.set(true);
    this.errorMessage.set(null);

    this.adminApi.getVerificationPolicy(courseId).subscribe({
      next: (pol) => {
        this.policy.set(pol);
        this.policyEnabled.set(pol.enabled);
        this.policyInterval.set(pol.intervalSeconds);
        this.loading.set(false);
      },
      error: (err: unknown) => {
        this.errorMessage.set(this.humanize(err, 'No se encontró política para el curso especificado.'));
        this.policy.set(null);
        this.loading.set(false);
      }
    });
  }

  onSavePolicy(): void {
    const courseId = this.policyCourseId().trim();
    if (!courseId || this.savingPolicy()) return;

    const enabled = this.policyEnabled();
    const reason = this.policyReason().trim();

    if (!enabled && !reason) {
      this.errorMessage.set('El motivo (reason) es obligatorio al deshabilitar la política.');
      return;
    }

    this.savingPolicy.set(true);
    this.errorMessage.set(null);
    this.successMessage.set(null);

    const idempotencyKey = generateUuidV4();
    this.adminApi
      .updateVerificationPolicy(
        {
          course_cohort_id: courseId,
          enabled,
          interval_seconds: this.policyInterval(),
          ...(reason ? { reason } : {})
        },
        idempotencyKey
      )
      .subscribe({
        next: (pol) => {
          this.policy.set(pol);
          this.successMessage.set('Política de verificación guardada.');
          this.savingPolicy.set(false);
        },
        error: (err: unknown) => {
          this.errorMessage.set(this.humanize(err, 'Error al guardar política de verificación.'));
          this.savingPolicy.set(false);
        }
      });
  }

  // Admin drafts methods
  onSearchDrafts(page = 0): void {
    const reason = this.draftReason().trim();
    if (!reason) {
      this.errorMessage.set('El motivo de consulta (reason) es obligatorio para auditar drafts.');
      return;
    }

    this.loading.set(true);
    this.errorMessage.set(null);

    this.adminApi.listAdminDrafts(reason, page, 20).subscribe({
      next: (res) => {
        this.drafts.set(res.items);
        this.draftPage.set(res.page);
        this.draftTotal.set(res.totalElements);
        this.loading.set(false);
      },
      error: (err: unknown) => {
        this.errorMessage.set(this.humanize(err, 'No se pudieron consultar los drafts.'));
        this.loading.set(false);
      }
    });
  }

  onViewDraftMetadata(draftId: string): void {
    const reason = this.draftReason().trim();
    if (!reason) return;

    this.adminApi.getAdminDraft(draftId, reason).subscribe({
      next: (draft) => {
        this.selectedDraft.set(draft);
      },
      error: (err: unknown) => {
        this.errorMessage.set(this.humanize(err, 'No se pudo obtener la metadata del draft.'));
      }
    });
  }

  closeDraftDetail(): void {
    this.selectedDraft.set(null);
  }

  // Audit events methods
  onSearchAudit(page = 0): void {
    const reason = this.auditReason().trim();
    if (!reason) {
      this.errorMessage.set('El motivo de consulta (reason) es obligatorio para auditar eventos.');
      return;
    }

    this.loading.set(true);
    this.errorMessage.set(null);

    const query: AdminAuditQuery = {
      reason,
      page,
      size: 20,
      ...(this.auditAction().trim() ? { action: this.auditAction().trim() } : {})
    };

    this.adminApi.listAuditEvents(query).subscribe({
      next: (res) => {
        this.auditEvents.set(res.items);
        this.auditPage.set(res.page);
        this.auditTotal.set(res.totalElements);
        this.loading.set(false);
      },
      error: (err: unknown) => {
        this.errorMessage.set(this.humanize(err, 'No se pudieron consultar los eventos de auditoría.'));
        this.loading.set(false);
      }
    });
  }

  // Gateway usage methods
  loadGatewayData(): void {
    this.loadingGateway.set(true);
    this.errorMessage.set(null);

    this.adminApi.getGatewayUsage().subscribe({
      next: (report) => {
        this.gatewayUsage.set(report);
      },
      error: (err: unknown) => {
        this.errorMessage.set(this.humanize(err, 'No se pudo obtener el resumen de uso del gateway.'));
      }
    });

    this.adminApi.getGatewayCalls(this.gatewayCallsLimit()).subscribe({
      next: (calls) => {
        this.gatewayCalls.set(calls);
        this.loadingGateway.set(false);
      },
      error: (err: unknown) => {
        if (!this.errorMessage()) {
          this.errorMessage.set(this.humanize(err, 'No se pudieron obtener las llamadas recientes del gateway.'));
        }
        this.loadingGateway.set(false);
      }
    });
  }

  readonly runColumns: GenericTableColumn[] = [
    { key: 'id', header: 'ID Corrida' },
    { key: 'state', header: 'Estado' },
    { key: 'progress', header: 'Progreso' },
    { key: 'mae', header: 'MAE Final' },
    { key: 'maxError', header: 'Max Error' },
    { key: 'createdAt', header: 'Fecha Creación' }
  ];
  readonly runActions: GenericTableAction[] = [{ id: 'run-detail', label: 'Detalle' }];
  readonly runRows = computed<GenericTableRow[]>(() =>
    this.runs().map((run) => ({
      id: run.id,
      state: run.state,
      progress: `${run.progress}%`,
      mae: run.maeFinal ?? '-',
      maxError: run.maxIndividualError ?? '-',
      createdAt: run.createdAt
    }))
  );

  onRunTableAction(event: { row: GenericTableRow }): void {
    this.onViewRunDetail(String(event.row['id']));
  }

  readonly draftColumns: GenericTableColumn[] = [
    { key: 'draftId', header: 'Draft ID' },
    { key: 'courseId', header: 'Course ID' },
    { key: 'targetType', header: 'Target' },
    { key: 'revision', header: 'Revisión' },
    { key: 'state', header: 'Estado' },
    { key: 'updatedAt', header: 'Actualizado' }
  ];
  readonly draftActions: GenericTableAction[] = [{ id: 'draft-info', label: 'Info' }];
  readonly draftRows = computed<GenericTableRow[]>(() =>
    this.drafts().map((draft) => ({
      draftId: draft.draftId,
      courseId: draft.courseId,
      targetType: draft.targetType,
      revision: draft.revision,
      state: draft.state,
      updatedAt: draft.updatedAt
    }))
  );

  onDraftTableAction(event: { row: GenericTableRow }): void {
    this.onViewDraftMetadata(String(event.row['draftId']));
  }

  readonly auditColumns: GenericTableColumn[] = [
    { key: 'eventId', header: 'Evento ID' },
    { key: 'action', header: 'Acción' },
    { key: 'actorId', header: 'Actor' },
    { key: 'actorRole', header: 'Rol' },
    { key: 'requestId', header: 'Request ID' },
    { key: 'occurredAt', header: 'Fecha' }
  ];
  readonly auditRows = computed<GenericTableRow[]>(() =>
    this.auditEvents().map((ev) => ({
      eventId: ev.eventId,
      action: ev.action,
      actorId: ev.actorId,
      actorRole: ev.actorRole,
      requestId: ev.requestId,
      occurredAt: ev.occurredAt
    }))
  );

  readonly gatewayUsageColumns: GenericTableColumn[] = [
    { key: 'function', header: 'Función' },
    { key: 'calls', header: 'Llamadas' },
    { key: 'errors', header: 'Errores' },
    { key: 'tokens', header: 'Tokens (In / Out)' },
    { key: 'avgLatency', header: 'Latencia Prom.' },
    { key: 'cost', header: 'Costo USD' },
    { key: 'limit', header: 'Límite Diario (Llamadas / Costo)' }
  ];
  readonly gatewayUsageRows = computed<GenericTableRow[]>(() =>
    (this.gatewayUsage()?.byFunction ?? []).map((item) => ({
      function: item.function,
      calls: item.calls,
      errors: item.errors,
      inputTokens: item.inputTokens,
      outputTokens: item.outputTokens,
      avgLatency: item.avgLatencyMs,
      cost: item.costUsd
    }))
  );

  /** Resumen del presupuesto diario de una función, o guion si no hay límite definido. */
  budgetSummary(functionName: string | number | boolean | null): string {
    const budget = this.gatewayUsage()?.budgets.find((b) => b.function === functionName);
    if (!budget) {
      return '-';
    }
    return `${budget.calls} / ${budget.limit.maxCalls} llamadas • $${budget.costUsd.toFixed(4)} / $${budget.limit.maxCostUsd.toFixed(2)}`;
  }

  readonly budgetColumns: GenericTableColumn[] = [
    { key: 'function', header: 'Función' },
    { key: 'period', header: 'Período' },
    { key: 'calls', header: 'Llamadas Consumidas' },
    { key: 'maxCalls', header: 'Límite Llamadas' },
    { key: 'cost', header: 'Costo Consumido' },
    { key: 'maxCost', header: 'Límite Costo' }
  ];
  readonly budgetRows = computed<GenericTableRow[]>(() =>
    (this.gatewayUsage()?.budgets ?? []).map((b) => ({
      function: b.function,
      period: b.period,
      calls: b.calls,
      maxCalls: b.limit.maxCalls,
      cost: b.costUsd,
      maxCost: b.limit.maxCostUsd
    }))
  );

  readonly gatewayCallColumns: GenericTableColumn[] = [
    { key: 'at', header: 'Fecha / Hora' },
    { key: 'function', header: 'Función' },
    { key: 'providerModel', header: 'Proveedor / Modelo' },
    { key: 'outcome', header: 'Resultado' },
    { key: 'latency', header: 'Latencia' },
    { key: 'tokens', header: 'Tokens (In / Out)' },
    { key: 'cost', header: 'Costo USD' },
    { key: 'attempts', header: 'Intentos' }
  ];
  readonly gatewayCallRows = computed<GenericTableRow[]>(() =>
    this.gatewayCalls().map((call) => ({
      at: call.at,
      function: call.function,
      provider: call.provider,
      model: call.model,
      outcome: call.outcome,
      latency: call.latencyMs,
      inputTokens: call.inputTokens,
      outputTokens: call.outputTokens,
      cost: call.costUsd,
      attempts: call.attempts
    }))
  );

  /** Mapea estados de corridas/drafts a tonos del kit (el texto siempre acompaña al color). */
  stateTone(state: string | number | boolean | null): Tone {
    switch (state) {
      case 'COMPLETED':
      case 'ACTIVE':
      case 'PUBLISHED':
        return 'success';
      case 'RUNNING':
      case 'PENDING':
      case 'IN_PROGRESS':
        return 'primary';
      case 'FAILED':
      case 'ERROR':
      case 'REJECTED':
        return 'danger';
      case 'DRAFT':
        return 'gold';
      default:
        return 'neutral';
    }
  }

  goBack(): void {
    void this.router.navigate(['/models']);
  }

  /** Traduce un error HTTP crudo a un mensaje humano, sin filtrar detalle técnico. */
  private humanize(err: unknown, fallback: string): string {
    if (err instanceof HttpErrorResponse) {
      return humanMessageFor(buildProblemDetail({ status: err.status, body: err.error }));
    }
    return fallback;
  }
}
