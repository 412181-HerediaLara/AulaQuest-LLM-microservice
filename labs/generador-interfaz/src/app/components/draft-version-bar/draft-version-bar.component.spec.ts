import { ComponentFixture, TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { DraftVersionBarComponent } from './draft-version-bar.component';

describe('DraftVersionBarComponent', () => {
  let component: DraftVersionBarComponent;
  let fixture: ComponentFixture<DraftVersionBarComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DraftVersionBarComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(DraftVersionBarComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('version', 1);
    fixture.componentRef.setInput('draftStatus', 'IN_REVIEW');
    fixture.componentRef.setInput('counts', { pending: 3, approved: 1, discarded: 1, total: 5 });
    fixture.detectChanges();
  });

  it('debe crearse correctamente', () => {
    expect(component).toBeTruthy();
    expect(component.isApproved()).toBe(false);
    expect(component.statusTone()).toBe('gold');
  });

  it('refleja tono verde e inmutabilidad al estar aprobado', () => {
    fixture.componentRef.setInput('draftStatus', 'APPROVED');
    fixture.detectChanges();

    expect(component.isApproved()).toBe(true);
    expect(component.statusTone()).toBe('green');
  });
});
