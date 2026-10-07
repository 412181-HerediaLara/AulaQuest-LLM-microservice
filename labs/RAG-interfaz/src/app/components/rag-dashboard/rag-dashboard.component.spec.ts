import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ToastService } from '@2026-p4-fe/ui';
import { of, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  RagDocumentView,
  RagIngestionJobView,
  RagQualityReport,
} from '../../models/rag-dashboard.models';
import { RagDashboardService } from '../../services/rag-dashboard.service';
import { RagDashboardComponent } from './rag-dashboard.component';

function doc(overrides: Partial<RagDocumentView> = {}): RagDocumentView {
  return {
    id: 'doc-1',
    course_cohort_id: 'cohort-1',
    filename: 'algebra.pdf',
    source_type: 'FILE',
    active: true,
    version: 1,
    page_count: 10,
    chunk_count: 20,
    pending_reindex_chunks: 0,
    created_at: '2026-10-05T00:00:00Z',
    file_size_bytes: 1024,
    preview_text: 'preview',
    ...overrides,
  };
}

function job(overrides: Partial<RagIngestionJobView> = {}): RagIngestionJobView {
  return {
    id: 'job-1',
    course_cohort_id: 'cohort-1',
    content_id: 'mat-algebra',
    source_type: 'FILE',
    version: 1,
    state: 'FAILED',
    attempts: 2,
    last_error: 'timeout',
    created_at: '2026-10-05T00:00:00Z',
    updated_at: '2026-10-05T00:01:00Z',
    document_id: null,
    ...overrides,
  };
}

const report: RagQualityReport = {
  document_id: 'doc-1',
  course_cohort_id: 'cohort-1',
  content_id: 'mat-algebra',
  version: 1,
  pages: 10,
  chars_per_page_avg: 500,
  non_printable_ratio: 0.01,
  pages_without_text: 0,
  threshold_value: 100,
  passed: true,
  evaluated_at: '2026-10-05T00:02:00Z',
};

describe('RagDashboardComponent', () => {
  let service: {
    listDocuments: ReturnType<typeof vi.fn>;
    listJobs: ReturnType<typeof vi.fn>;
    getQualityReport: ReturnType<typeof vi.fn>;
    activate: ReturnType<typeof vi.fn>;
    retryJob: ReturnType<typeof vi.fn>;
    mutating: ReturnType<typeof signal<string | null>>;
  };

  let toast: { show: ReturnType<typeof vi.fn> };

  beforeEach(async () => {
    service = {
      listDocuments: vi.fn(),
      listJobs: vi.fn(),
      getQualityReport: vi.fn(),
      activate: vi.fn(),
      retryJob: vi.fn(),
      mutating: signal<string | null>(null),
    };
    toast = { show: vi.fn() };

    await TestBed.configureTestingModule({
      imports: [RagDashboardComponent],
      providers: [
        { provide: RagDashboardService, useValue: service },
        { provide: ToastService, useValue: toast },
      ],
    }).compileComponents();
  });

  it('loads documents and jobs and computes the KPIs', () => {
    service.listDocuments.mockReturnValue(of([doc(), doc({ id: 'doc-2', active: false })]));
    service.listJobs.mockReturnValue(of([job(), job({ id: 'job-2', state: 'RUNNING' })]));

    const fixture = TestBed.createComponent(RagDashboardComponent);
    fixture.componentInstance.courseCohortId.set('cohort-1');
    fixture.componentInstance.load();

    expect(fixture.componentInstance.documents().length).toBe(2);
    expect(fixture.componentInstance.activeCount()).toBe(1);
    expect(fixture.componentInstance.inProgressCount()).toBe(1);
    expect(fixture.componentInstance.failedCount()).toBe(1);
  });

  it('shows the RFC 7807 detail when loading fails', () => {
    service.listDocuments.mockReturnValue(of([]));
    service.listJobs.mockReturnValue(
      throwError(() => ({ problem: { detail: 'El actor no puede administrar este curso' } })),
    );

    const fixture = TestBed.createComponent(RagDashboardComponent);
    fixture.componentInstance.courseCohortId.set('cohort-1');
    fixture.componentInstance.load();

    expect(fixture.componentInstance.error()).toBe('El actor no puede administrar este curso');
  });

  it('opens the report modal with the loaded report', () => {
    service.getQualityReport.mockReturnValue(of(report));
    const fixture = TestBed.createComponent(RagDashboardComponent);

    fixture.componentInstance.openReport(doc());

    expect(fixture.componentInstance.report()).toEqual(report);
    expect(fixture.componentInstance.reportOpen()).toBe(true);
  });

  it('activates a pending material and replaces it in the list', () => {
    const pending = doc({ id: 'doc-2', active: false });
    service.activate.mockReturnValue(of(doc({ id: 'doc-2', active: true })));
    const fixture = TestBed.createComponent(RagDashboardComponent);
    fixture.componentInstance.documents.set([pending]);

    fixture.componentInstance.activate(pending);

    expect(service.activate).toHaveBeenCalledWith('doc-2');
    expect(fixture.componentInstance.documents()[0].active).toBe(true);
    expect(toast.show).toHaveBeenCalled();
  });

  it('shows the RFC 7807 detail when activating fails', () => {
    const pending = doc({ id: 'doc-9', active: false });
    service.activate.mockReturnValue(
      throwError(() => ({ problem: { detail: 'El material fue retirado' } })),
    );
    const fixture = TestBed.createComponent(RagDashboardComponent);

    fixture.componentInstance.activate(pending);

    expect(fixture.componentInstance.error()).toBe('El material fue retirado');
  });

  it('shows the RFC 7807 detail when retrying fails', () => {
    service.retryJob.mockReturnValue(
      throwError(() => ({
        problem: { detail: 'Solo se pueden reintentar trabajos en estado FAILED' },
      })),
    );
    const fixture = TestBed.createComponent(RagDashboardComponent);

    fixture.componentInstance.retryJob('job-1');

    expect(fixture.componentInstance.error()).toBe(
      'Solo se pueden reintentar trabajos en estado FAILED',
    );
  });
});
