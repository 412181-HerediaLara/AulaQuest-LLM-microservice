import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { RagQualityReport } from '../../models/rag-dashboard.models';
import { QualityReportModalComponent } from './quality-report-modal.component';

const report: RagQualityReport = {
  document_id: 'doc-1',
  course_cohort_id: 'cohort-1',
  content_id: 'mat-algebra',
  version: 1,
  pages: 10,
  chars_per_page_avg: 500,
  non_printable_ratio: 0.012,
  pages_without_text: 0,
  threshold_value: 100,
  passed: true,
  evaluated_at: '2026-10-05T00:02:00Z',
};

describe('QualityReportModalComponent', () => {
  let fixture: ComponentFixture<QualityReportModalComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [QualityReportModalComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(QualityReportModalComponent);
  });

  it('derives the subtitle and the non-printable percentage from the report', () => {
    fixture.componentRef.setInput('report', report);

    expect(fixture.componentInstance.subtitle()).toBe('mat-algebra · v1');
    expect(fixture.componentInstance.nonPrintablePercent()).toBe('1.20');
  });

  it('stays empty and safe without a report', () => {
    expect(fixture.componentInstance.subtitle()).toBe('');
    expect(fixture.componentInstance.nonPrintablePercent()).toBe('0.00');
  });
});
