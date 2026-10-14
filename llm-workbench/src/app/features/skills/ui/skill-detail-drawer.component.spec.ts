import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { SkillDetailDrawerComponent } from './skill-detail-drawer.component';

describe('SkillDetailDrawerComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('does not change a public skill visibility when editing metadata only', () => {
    TestBed.configureTestingModule({ imports: [SkillDetailDrawerComponent] });
    const fixture = TestBed.createComponent(SkillDetailDrawerComponent);
    fixture.componentRef.setInput('skill', {
      skillKey: 'public-skill', name: 'Public', description: 'Description', tags: [],
      isFavorite: false, visibility: 'PUBLIC'
    });
    const emitted = vi.fn();
    fixture.componentInstance.editMetadata.subscribe(emitted);

    fixture.componentInstance.openEditForm();
    fixture.componentInstance.onSubmitEdit();

    expect(emitted).toHaveBeenCalledWith({
      skillKey: 'public-skill', name: 'Public', description: undefined, ifMatch: undefined
    });
    fixture.destroy();
  });
});
