import { ComponentFixture, TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { DraftQuestion } from '../../models/generator.models';
import { DraftQuestionCardComponent } from './draft-question-card.component';

describe('DraftQuestionCardComponent', () => {
  let component: DraftQuestionCardComponent;
  let fixture: ComponentFixture<DraftQuestionCardComponent>;

  const mockQuestion: DraftQuestion = {
    id: 'q-1',
    position: 1,
    type: 'MULTIPLE_CHOICE',
    difficulty: 'MEDIUM',
    review_status: 'PENDING',
    statement: '¿Cuál es la complejidad temporal promedio de Quicksort?',
    options: ['O(n)', 'O(n log n)', 'O(n^2)', 'O(log n)'],
    correct_option_index: 1,
    edited: false,
    generation_failed: false,
    regenerations_used: 0,
    regenerations_left: 3,
    source: {
      document_id: 'doc-algo',
      document_name: 'Algoritmos y Estructuras',
      page_number: 42,
      text: 'Quicksort tiene una complejidad promedio de O(n log n).',
    },
  };

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DraftQuestionCardComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(DraftQuestionCardComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('question', mockQuestion);
    fixture.detectChanges();
  });

  it('debe crearse correctamente e inicializar campos', () => {
    expect(component).toBeTruthy();
    expect(component.statementInput()).toBe('¿Cuál es la complejidad temporal promedio de Quicksort?');
    expect(component.reviewStatusTone()).toBe('gold');
  });

  it('emite evento de guardado con el payload editado', () => {
    let emittedPayload: any = null;
    component.saveEdition.subscribe(event => {
      emittedPayload = event;
    });

    component.statementInput.set('Enunciado modificado.');
    component.onSave();

    expect(emittedPayload).toBeTruthy();
    expect(emittedPayload.questionId).toBe('q-1');
    expect(emittedPayload.payload.statement).toBe('Enunciado modificado.');
  });
});
