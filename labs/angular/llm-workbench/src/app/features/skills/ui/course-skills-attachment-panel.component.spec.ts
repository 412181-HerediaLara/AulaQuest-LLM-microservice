import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type {
  ContextBudgetEstimate,
  CourseSkillAttachment,
  EvaluatorSkillSummary
} from '../models/skill.models';
import { CourseSkillsAttachmentPanelComponent } from './course-skills-attachment-panel.component';

const catalog: readonly EvaluatorSkillSummary[] = [
  { skillKey: 'k1', name: 'Skill 1', description: 'd1', tags: [], isFavorite: false },
  { skillKey: 'k2', name: 'Skill 2', description: 'd2', tags: [], isFavorite: false }
];

const attached: readonly CourseSkillAttachment[] = [
  { skillKey: 'k1', name: 'Skill 1', description: 'd1', version: 1, isActive: true, tags: [], isFavorite: false },
  { skillKey: 'k2', name: 'Skill 2', description: 'd2', version: 1, isActive: false, tags: [], isFavorite: false }
];

const estimate = (withinLimit: boolean): ContextBudgetEstimate => ({
  model: 'unknown',
  estimatedTokens: 120,
  limitTokens: 8000,
  components: { k1: 120 },
  exactTokenizer: false,
  withinLimit
});

function build(inputs: {
  catalog?: readonly EvaluatorSkillSummary[];
  attachedSkills?: readonly CourseSkillAttachment[];
  contextEstimate?: ContextBudgetEstimate | null;
  canSave?: boolean;
  loadError?: string | null;
  } = {}) {
  TestBed.resetTestingModule();
  TestBed.configureTestingModule({ imports: [CourseSkillsAttachmentPanelComponent] });
  const fixture = TestBed.createComponent(CourseSkillsAttachmentPanelComponent);
  fixture.componentRef.setInput('catalog', inputs.catalog ?? catalog);
  fixture.componentRef.setInput('attachedSkills', inputs.attachedSkills ?? attached);
  fixture.componentRef.setInput('contextEstimate', inputs.contextEstimate ?? null);
  fixture.componentRef.setInput('canSave', inputs.canSave ?? true);
  fixture.componentRef.setInput('loadError', inputs.loadError ?? null);
  fixture.detectChanges();
  return {
    fixture,
    component: fixture.componentInstance,
    element: fixture.nativeElement as HTMLElement
  };
}

describe('CourseSkillsAttachmentPanelComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('pre-marca las skills activas, avisa por el error de carga y bloquea el guardado', () => {
    const { component, element } = build({
      catalog: [],
      loadError: 'No se pudieron cargar',
      canSave: false
    });

    expect(component.selectedKeys()).toEqual(['k1']);
    expect(component.selectedCount()).toBe(1);
    expect(element.querySelector('generic-callout')?.textContent).toContain('No se pudieron cargar');
    expect(element.querySelector('generic-empty-state')).not.toBeNull();

    let emitted: readonly string[] | undefined;
    component.updateAttachments.subscribe((keys) => (emitted = keys));
    component.onSave();
    expect(emitted).toBeUndefined();

    const saveButton = element.querySelector('.panel-actions generic-button button') as HTMLButtonElement;
    expect(saveButton.disabled).toBe(true);
  });

  it('muestra el presupuesto de contexto y refleja el límite excedido', () => {
    const within = build({ contextEstimate: estimate(true) });
    expect(within.element.querySelector('.panel-header generic-badge')?.textContent).toContain('120 tokens');
    expect(within.element.querySelector('.panel-header generic-badge')?.textContent).toContain('de 8000');
    expect(within.component.selectedCount()).toBe(1);

    const exceeded = build({ contextEstimate: estimate(false) });
    expect(exceeded.element.querySelector('.panel-header generic-badge')).not.toBeNull();
  });

  it('alterna la selección con los checkboxes y guarda las claves elegidas', () => {
    const { component, element } = build({ contextEstimate: estimate(true) });
    const emitted: (readonly string[])[] = [];
    component.selectionChange.subscribe((keys) => emitted.push(keys));
    const saved: (readonly string[])[] = [];
    component.updateAttachments.subscribe((keys) => saved.push(keys));

    const checkboxes = Array.from(element.querySelectorAll('generic-checkbox input')) as HTMLInputElement[];
    expect(checkboxes).toHaveLength(2);
    expect(checkboxes[0].checked).toBe(true);
    expect(checkboxes[1].checked).toBe(false);

    checkboxes[1].checked = true;
    checkboxes[1].dispatchEvent(new Event('change'));

    expect(component.selectedKeys()).toEqual(['k1', 'k2']);
    expect(component.isSelected()('k2')).toBe(true);
    expect(emitted.at(-1)).toEqual(['k1', 'k2']);

    checkboxes[0].checked = false;
    checkboxes[0].dispatchEvent(new Event('change'));

    expect(component.selectedKeys()).toEqual(['k2']);
    expect(emitted.at(-1)).toEqual(['k2']);

    const saveButton = element.querySelector('.panel-actions generic-button') as HTMLElement;
    saveButton.click();
    expect(saved).toEqual([['k2']]);
  });

  it('permite inicializar la selección desde afuera', () => {
    const { component } = build({ attachedSkills: [] });
    const emitted: (readonly string[])[] = [];
    component.selectionChange.subscribe((keys) => emitted.push(keys));

    component.initSelected(['k2', 'k1']);

    expect(component.selectedKeys()).toEqual(['k2', 'k1']);
    expect(emitted).toEqual([['k2', 'k1']]);
  });

  it('no guarda y no re-marca cuando canSave es falso', () => {
    const { component } = build({ canSave: false });
    const updateAttachments = vi.fn();
    component.updateAttachments.subscribe(updateAttachments);

    component.onSave();

    expect(updateAttachments).not.toHaveBeenCalled();
  });
});
