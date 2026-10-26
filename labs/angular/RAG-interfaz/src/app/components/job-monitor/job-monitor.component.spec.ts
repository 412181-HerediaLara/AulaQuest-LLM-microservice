import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { RagIngestionJobView } from '../../models/rag-dashboard.models';
import { JobMonitorComponent } from './job-monitor.component';

function job(overrides: Partial<RagIngestionJobView> = {}): RagIngestionJobView {
  return {
    id: 'job-1',
    course_cohort_id: 'cohort-1',
    content_id: 'mat-algebra',
    source_type: 'FILE',
    version: 1,
    state: 'SUCCEEDED',
    attempts: 1,
    last_error: null,
    created_at: '2026-10-05T00:00:00Z',
    updated_at: '2026-10-05T00:00:00Z',
    document_id: null,
    ...overrides,
  };
}

describe('JobMonitorComponent', () => {
  let fixture: ComponentFixture<JobMonitorComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [JobMonitorComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(JobMonitorComponent);
  });

  it('renders one row per job', () => {
    fixture.componentRef.setInput('jobs', [
      job({ id: 'job-a', state: 'SUCCEEDED' }),
      job({ id: 'job-b', state: 'FAILED', last_error: 'timeout' }),
    ]);
    fixture.detectChanges();

    const rows = fixture.nativeElement.querySelectorAll('tbody tr');
    expect(rows.length).toBe(2);
  });

  it('shows the retry button only for FAILED jobs', () => {
    fixture.componentRef.setInput('jobs', [
      job({ id: 'job-a', state: 'SUCCEEDED' }),
      job({ id: 'job-b', state: 'FAILED' }),
      job({ id: 'job-c', state: 'RUNNING' }),
    ]);
    fixture.detectChanges();

    const labels = Array.from(
      fixture.nativeElement.querySelectorAll('generic-button') as NodeListOf<HTMLElement>,
    ).map(button => button.textContent?.trim());
    expect(labels).toEqual(['Reintentar']);
  });

  it('emits the job id when Reintentar is clicked', () => {
    const emitted: string[] = [];
    fixture.componentRef.setInput('jobs', [job({ id: 'job-b', state: 'FAILED' })]);
    fixture.componentInstance.retry.subscribe(id => emitted.push(id));
    fixture.detectChanges();

    const button = fixture.nativeElement.querySelector('generic-button button');
    button?.dispatchEvent(new MouseEvent('click', { bubbles: true }));

    expect(emitted).toEqual(['job-b']);
  });

  it('maps the badge tone for each terminal state', () => {
    expect(fixture.componentInstance.toneFor('QUEUED')).toBe('cyan');
    expect(fixture.componentInstance.toneFor('RUNNING')).toBe('gold');
    expect(fixture.componentInstance.toneFor('SUCCEEDED')).toBe('green');
    expect(fixture.componentInstance.toneFor('FAILED')).toBe('red');
    expect(fixture.componentInstance.toneFor('DEAD_LETTER')).toBe('neutral');
  });
});
