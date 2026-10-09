import { ComponentFixture, TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { DraftQuestionListComponent } from './draft-question-list.component';

describe('DraftQuestionListComponent', () => {
  let component: DraftQuestionListComponent;
  let fixture: ComponentFixture<DraftQuestionListComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DraftQuestionListComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(DraftQuestionListComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('questions', []);
    fixture.detectChanges();
  });

  it('debe crearse correctamente con lista vacía', () => {
    expect(component).toBeTruthy();
    expect(component.filteredQuestions().length).toBe(0);
  });

  it('filtra preguntas por estado de revisión', () => {
    fixture.componentRef.setInput('questions', [
      {
        id: 'q-1',
        position: 1,
        type: 'MULTIPLE_CHOICE',
        difficulty: 'MEDIUM',
        review_status: 'PENDING',
        statement: 'Pregunta 1',
        edited: false,
        generation_failed: false,
        regenerations_used: 0,
        regenerations_left: 3,
        source: { document_id: 'd1', document_name: 'D1', page_number: 1, text: 'T1' },
      },
      {
        id: 'q-2',
        position: 2,
        type: 'TRUE_FALSE',
        difficulty: 'EASY',
        review_status: 'APPROVED',
        statement: 'Pregunta 2',
        edited: false,
        generation_failed: false,
        regenerations_used: 0,
        regenerations_left: 3,
        source: { document_id: 'd1', document_name: 'D1', page_number: 2, text: 'T2' },
      },
    ]);
    fixture.detectChanges();

    expect(component.filteredQuestions().length).toBe(2);

    component.activeFilter.set('APPROVED');
    expect(component.filteredQuestions().length).toBe(1);
    expect(component.filteredQuestions()[0].id).toBe('q-2');
  });
});
