import { ComponentFixture, TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { GenerationRequestFormComponent } from './generation-request-form.component';

describe('GenerationRequestFormComponent', () => {
  let component: GenerationRequestFormComponent;
  let fixture: ComponentFixture<GenerationRequestFormComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [GenerationRequestFormComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(GenerationRequestFormComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('debe crearse correctamente con valores por defecto', () => {
    expect(component).toBeTruthy();
    expect(component.typeSum()).toBe(100);
    expect(component.diffSum()).toBe(100);
    expect(component.isFormValid()).toBe(true);
    expect(component.documentsText()).toBe('a1000000-0000-0000-0000-000000000001');
  });

  it('invalida el formulario si los tipos de pregunta no suman 100', () => {
    component.typeMultipleChoice.set(50);
    expect(component.typeSum()).toBe(50);
    expect(component.isTypeSumValid()).toBe(false);
    expect(component.isFormValid()).toBe(false);
  });

  it('parsea documentos y rangos de página correctamente', () => {
    component.documentsText.set('doc-1, 1, 10\ndoc-2\ndoc-3, 5, 8');
    const docs = component.parsedDocuments();
    expect(docs.length).toBe(3);
    expect(docs[0]).toEqual({ document_id: 'doc-1', page_from: 1, page_to: 10 });
    expect(docs[1]).toEqual({ document_id: 'doc-2' });
    expect(docs[2]).toEqual({ document_id: 'doc-3', page_from: 5, page_to: 8 });
  });
});
