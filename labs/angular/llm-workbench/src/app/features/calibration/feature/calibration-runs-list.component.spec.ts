import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { CalibrationStore } from '../data-access/calibration-store';
import { CalibrationRunsListComponent } from './calibration-runs-list.component';

describe('CalibrationRunsListComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('filters and counts runs from the loaded paginated history', () => {
    const historyRuns = [
      { id: 'run-1', courseId: 'course-1', rubricVersionId: 'rubric-1', goldenSetVersionId: 'set-1', createdAt: '2026-10-10T00:00:00Z', state: 'PASSED' },
      { id: 'run-2', courseId: 'course-1', rubricVersionId: 'rubric-2', goldenSetVersionId: 'set-2', createdAt: '2026-10-11T00:00:00Z', state: 'FAILED' }
    ];
    const loadHistory = vi.fn(() => of({ items: historyRuns, totalElements: 2 }));
    const loadStabilityGroups = vi.fn(() => of([]));
    const courseId = signal('course-1');
    TestBed.configureTestingModule({
      imports: [CalibrationRunsListComponent],
      providers: [
        provideRouter([]),
        {
          provide: CalibrationStore,
          useValue: {
            loading: signal(false),
            error: signal(null),
            runs: signal([]),
            history: signal({ items: historyRuns, totalElements: 2 }),
            stabilityGroups: signal([]),
            loadHistory,
            loadStabilityGroups
          }
        },
        { provide: WorkbenchContextStore, useValue: { courseId, mode: signal('LIVE') } }
      ]
    });

    const fixture = TestBed.createComponent(CalibrationRunsListComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;
    expect(component.hasRuns()).toBe(true);
    expect(component.filteredRuns().map((run) => run.id)).toEqual(['run-1', 'run-2']);
    expect(component.counts()).toMatchObject({ ALL: 2, PASSED: 1, FAILED: 1 });
    courseId.set('course-2');
    fixture.detectChanges();
    expect(loadHistory).toHaveBeenLastCalledWith('course-2', 0, 20);
    expect(loadStabilityGroups).toHaveBeenLastCalledWith('course-2');
    fixture.destroy();
  });
});
