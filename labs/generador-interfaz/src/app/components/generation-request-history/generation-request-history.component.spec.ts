import { ComponentFixture, TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { GenerationRequestHistoryListComponent } from './generation-request-history.component';

describe('GenerationRequestHistoryListComponent', () => {
  let component: GenerationRequestHistoryListComponent;
  let fixture: ComponentFixture<GenerationRequestHistoryListComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [GenerationRequestHistoryListComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(GenerationRequestHistoryListComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('requests', []);
    fixture.detectChanges();
  });

  it('debe crearse correctamente', () => {
    expect(component).toBeTruthy();
  });

  it('muestra empty state cuando no hay pedidos', () => {
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('generic-empty-state')).toBeTruthy();
  });

  it('renderiza la lista de pedidos cuando existen', () => {
    fixture.componentRef.setInput('requests', [
      {
        id: 'req-1',
        course_cohort_id: 'coh-1',
        status: 'READY',
        total_questions: 5,
        attempts: 1,
        created_at: '2026-10-09T10:00:00Z',
      },
    ]);
    fixture.detectChanges();

    const items = fixture.nativeElement.querySelectorAll('.request-item');
    expect(items.length).toBe(1);
  });
});
