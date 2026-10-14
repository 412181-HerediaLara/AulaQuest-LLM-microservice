import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { CaseFormDialogComponent } from './case-form-dialog.component';

describe('CaseFormDialogComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('starts with blank reference scores and requires teacher input before saving', () => {
    TestBed.configureTestingModule({
      imports: [CaseFormDialogComponent],
      providers: [{ provide: WorkbenchContextStore, useValue: { actorId: () => 'teacher-1' } }]
    });
    const fixture = TestBed.createComponent(CaseFormDialogComponent);
    const component = fixture.componentInstance;
    const save = vi.fn();
    component.save.subscribe(save);
    fixture.detectChanges();

    expect(component.autonomy()).toBeNull();
    expect(component.clarity()).toBeNull();
    expect(component.compliance()).toBeNull();
    expect(component.efficiency()).toBeNull();
    expect(component.progression()).toBeNull();
    expect(component.standardScoresComplete()).toBe(false);
    expect(component.challenge()).toBe('');
    component.onSubmit();
    expect(save).not.toHaveBeenCalled();
    fixture.destroy();
  });
});
