import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { forkJoin } from 'rxjs';
import {
  GenericBadge,
  GenericButton,
  GenericCallout,
  GenericCard,
  GenericEmptyState,
  GenericSpinner,
  GenericStat,
  ToastService,
} from '@2026-p4-fe/ui';
import {
  ProblemDetail,
  RagDocumentView,
  RagIngestionJobView,
  RagQualityReport,
} from '../../models/rag-dashboard.models';
import { RagDashboardService } from '../../services/rag-dashboard.service';
import { JobMonitorComponent } from '../job-monitor/job-monitor.component';
import { QualityReportModalComponent } from '../quality-report-modal/quality-report-modal.component';

@Component({
  selector: 'app-rag-dashboard',
  standalone: true,
  imports: [
    JobMonitorComponent,
    QualityReportModalComponent,
    GenericBadge,
    GenericButton,
    GenericCallout,
    GenericCard,
    GenericEmptyState,
    GenericSpinner,
    GenericStat,
  ],
  templateUrl: './rag-dashboard.component.html',
  styleUrl: './rag-dashboard.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RagDashboardComponent {
  private readonly service = inject(RagDashboardService);
  private readonly toast = inject(ToastService);

  /** Id de la cohorte a monitorear. */
  readonly courseCohortId = signal<string>('');

  readonly documents = signal<RagDocumentView[]>([]);
  readonly jobs = signal<RagIngestionJobView[]>([]);

  readonly loading = signal(false);
  readonly error = signal<string | null>(null);

  /** Id del recurso con una mutación en curso (activar / reintentar). */
  readonly mutating = this.service.mutating;

  // KPIs derivados.
  readonly activeCount = computed(() => this.documents().filter(d => d.active).length);
  readonly inProgressCount = computed(
    () => this.jobs().filter(j => j.state === 'QUEUED' || j.state === 'RUNNING').length,
  );
  readonly failedCount = computed(() => this.jobs().filter(j => j.state === 'FAILED').length);

  // Reporte de calidad (modal).
  readonly report = signal<RagQualityReport | null>(null);
  readonly reportOpen = signal(false);
  readonly reportLoading = signal(false);

  load(): void {
    const cohort = this.courseCohortId().trim();
    if (!cohort) {
      this.error.set('Ingresá el id de la cohorte (course_cohort_id).');
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    forkJoin({
      documents: this.service.listDocuments(cohort),
      jobs: this.service.listJobs(cohort),
    }).subscribe({
      next: ({ documents, jobs }) => {
        this.documents.set(documents);
        this.jobs.set(jobs);
        this.loading.set(false);
      },
      error: (err: { problem?: ProblemDetail }) => {
        this.error.set(RagDashboardService.describeError(err.problem));
        this.loading.set(false);
      },
    });
  }

  openReport(document: RagDocumentView): void {
    this.report.set(null);
    this.reportOpen.set(true);
    this.reportLoading.set(true);
    this.service.getQualityReport(document.id).subscribe({
      next: report => {
        this.report.set(report);
        this.reportLoading.set(false);
      },
      error: (err: { problem?: ProblemDetail }) => {
        this.reportLoading.set(false);
        this.error.set(RagDashboardService.describeError(err.problem));
        this.reportOpen.set(false);
      },
    });
  }

  activate(document: RagDocumentView): void {
    this.service.activate(document.id).subscribe({
      next: updated => {
        this.documents.update(list => list.map(d => (d.id === updated.id ? updated : d)));
        this.toast.show(`Material "${updated.file_name}" activado.`, { tone: 'green' });
      },
      error: (err: { problem?: ProblemDetail }) => {
        this.error.set(RagDashboardService.describeError(err.problem));
      },
    });
  }

  retryJob(jobId: string): void {
    this.error.set(null);
    this.service.retryJob(jobId).subscribe({
      next: updated => {
        this.jobs.update(list => list.map(j => (j.id === updated.id ? updated : j)));
        this.toast.show('Trabajo reencolado (QUEUED).', { tone: 'green' });
      },
      error: (err: { problem?: ProblemDetail }) => {
        this.error.set(RagDashboardService.describeError(err.problem));
      },
    });
  }

  onReportClosed(): void {
    this.reportOpen.set(false);
  }
}
