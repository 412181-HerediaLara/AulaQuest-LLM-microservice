import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { RubricStore } from '../data-access/rubric.store';
import type { RubricSummary, RubricTemplateSummary } from '../models/rubric.models';
import { RubricListPageComponent } from './rubric-list-page.component';

const draft: RubricSummary = {
  id: 'rub-1',
  familyId: 'fam-1',
  version: 1,
  revision: 1,
  name: 'Borrador',
  state: 'DRAFT'
};

const published: RubricSummary = {
  id: 'rub-2',
  familyId: 'fam-1',
  version: 2,
  revision: 3,
  name: 'Publicada',
  state: 'PUBLISHED',
  templateOriginVersionId: 'tpl-origin'
};

const templates: readonly RubricTemplateSummary[] = [
  { id: 'tpl-1', name: 'Plantilla General' },
  { id: 'tpl-2', name: 'Plantilla Estricta' }
];

const clipboardWriteText = vi.fn(() => Promise.resolve());

const flush = (): Promise<void> => new Promise((resolve) => setTimeout(resolve, 0));

function build() {
  const rubrics = signal<readonly RubricSummary[]>([]);
  const templateList = signal<readonly RubricTemplateSummary[]>([]);
  const loading = signal(true);
  const loadRubrics = vi.fn(() => Promise.resolve());
  const loadTemplates = vi.fn(() => Promise.resolve());
  const createDraft = vi.fn(() => Promise.resolve({ ...draft, id: 'rub-new' }));

  TestBed.resetTestingModule();
  TestBed.configureTestingModule({
    imports: [RubricListPageComponent],
    providers: [
      provideRouter([]),
      {
        provide: RubricStore,
        useValue: {
          rubrics: rubrics.asReadonly(),
          templates: templateList.asReadonly(),
          loading: loading.asReadonly(),
          loadRubrics,
          loadTemplates,
          createDraft
        }
      },
      {
        provide: WorkbenchContextStore,
        useValue: { mode: signal('LIVE'), courseId: signal('course-1') }
      }
    ]
  });

  const router = TestBed.inject(Router);
  const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
  const fixture = TestBed.createComponent(RubricListPageComponent);
  fixture.detectChanges();
  return {
    rubrics,
    templateList,
    loading,
    loadRubrics,
    loadTemplates,
    createDraft,
    navigate,
    fixture,
    component: fixture.componentInstance,
    element: fixture.nativeElement as HTMLElement
  };
}

function setNativeValue(control: HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement, value: string): void {
  control.value = value;
  control.dispatchEvent(new Event(control.tagName === 'SELECT' ? 'change' : 'input'));
}

function buttonByText(host: HTMLElement, text: string): HTMLElement {
  const buttons = Array.from(host.querySelectorAll('generic-button')) as HTMLElement[];
  const button = buttons.find((item) => (item.textContent ?? '').trim() === text);
  if (!button) throw new Error(`No se encontró el botón "${text}"`);
  return button;
}

describe('RubricListPageComponent', () => {
  beforeEach(() => {
    clipboardWriteText.mockReset();
    clipboardWriteText.mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: { writeText: clipboardWriteText }
    });
  });

  afterEach(() => TestBed.resetTestingModule());

  it('carga rúbricas y plantillas y muestra carga, vacío y tarjetas con navegación', () => {
    const { rubrics, templateList, loading, loadRubrics, loadTemplates, navigate, fixture, element } = build();

    expect(loadRubrics).toHaveBeenCalled();
    expect(loadTemplates).toHaveBeenCalled();
    expect(element.querySelector('.loading-hint')).not.toBeNull();

    loading.set(false);
    fixture.detectChanges();
    expect(element.querySelector('generic-empty-state')).not.toBeNull();

    templateList.set(templates);
    rubrics.set([draft, published]);
    fixture.detectChanges();

    const cards = Array.from(element.querySelectorAll('.rubrics-grid .rubric-card'));
    expect(cards).toHaveLength(2);
    expect(cards[1].querySelector('.template-label')?.textContent).toContain('Basada en plantilla');
    expect(component(fixture).templateOptions()).toEqual([
      { value: 'tpl-1', label: 'Plantilla General' },
      { value: 'tpl-2', label: 'Plantilla Estricta' }
    ]);

    buttonByText(cards[0] as HTMLElement, 'Ver dimensiones y ponderaciones →').click();
    expect(navigate).toHaveBeenCalledWith(['/rubrics', 'rub-1']);
  });

  it('crea un borrador válido y maneja el portapapeles', async () => {
    const { templateList, loading, createDraft, navigate, fixture, element } = build();
    templateList.set(templates);
    loading.set(false);
    fixture.detectChanges();

    buttonByText(element, '+ Nueva Rúbrica').click();
    fixture.detectChanges();
    expect(element.querySelector('.create-card')).not.toBeNull();

    buttonByText(element, 'Copiar prompt modelo').click();
    await flush();
    fixture.detectChanges();
    expect(component(fixture).guideMessage()).toContain('Copiado');

    clipboardWriteText.mockRejectedValueOnce(new Error('denied'));
    buttonByText(element, 'Copiar plantilla JSON').click();
    await flush();
    fixture.detectChanges();
    expect(component(fixture).guideMessage()).toContain('No se pudo copiar');

    const card = element.querySelector('.create-card') as HTMLElement;
    buttonByText(card, 'Crear y Abrir Editor').click();
    expect(createDraft).not.toHaveBeenCalled();

    setNativeValue(card.querySelector('generic-input input') as HTMLInputElement, 'Nueva rúbrica');
    setNativeValue(card.querySelector('generic-select select') as HTMLSelectElement, 'tpl-2');
    buttonByText(card, 'Crear y Abrir Editor').click();
    await flush();

    expect(createDraft).toHaveBeenCalledWith({ name: 'Nueva rúbrica', templateVersionId: 'tpl-2' });
    expect(navigate).toHaveBeenCalledWith(['/rubrics', 'rub-new']);
    expect(component(fixture).showCreateForm()).toBe(false);
  });

  it('cancela la creación del borrador', () => {
    const { loading, fixture, element } = build();
    loading.set(false);
    fixture.detectChanges();

    buttonByText(element, '+ Nueva Rúbrica').click();
    fixture.detectChanges();
    buttonByText(element.querySelector('.create-card') as HTMLElement, 'Cancelar').click();

    expect(component(fixture).showCreateForm()).toBe(false);
  });
});

function component(fixture: { componentInstance: RubricListPageComponent }): RubricListPageComponent {
  return fixture.componentInstance;
}
