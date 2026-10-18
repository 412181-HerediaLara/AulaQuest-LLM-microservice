import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { EvaluatorSkillSummary, EvaluatorSkillVersion } from '../models/skill.models';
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

const sampleSkill = (): EvaluatorSkillSummary => ({
  skillKey: 'k1',
  name: 'Skill Uno',
  description: 'Descripción',
  tags: ['a', 'b'],
  isFavorite: false,
  visibility: 'PRIVATE'
});

const sampleVersion = (
  id: string,
  state: EvaluatorSkillVersion['state'],
  version = 1
): EvaluatorSkillVersion => ({
  skillVersionId: id,
  artifactId: `art-${id}`,
  skillKey: 'k1',
  name: 'Skill Uno',
  description: 'Descripción',
  version,
  state,
  contentHash: `hash-${id}`,
  contentMarkdown: `# ${id}`
});

function renderDrawer(
  skill: EvaluatorSkillSummary | null = sampleSkill(),
  versions: readonly EvaluatorSkillVersion[] = [],
  isOpen = true
) {
  TestBed.resetTestingModule();
  TestBed.configureTestingModule({ imports: [SkillDetailDrawerComponent] });
  const fixture = TestBed.createComponent(SkillDetailDrawerComponent);
  fixture.componentRef.setInput('skill', skill);
  fixture.componentRef.setInput('versions', versions);
  fixture.componentRef.setInput('isOpen', isOpen);
  fixture.detectChanges();
  return {
    fixture,
    component: fixture.componentInstance,
    element: fixture.nativeElement as HTMLElement
  };
}

function setNativeValue(control: HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement, value: string): void {
  control.value = value;
  const eventName = control.tagName === 'SELECT' ? 'change' : 'input';
  control.dispatchEvent(new Event(eventName));
}

function clickButtonByText(host: HTMLElement, scope: string, text: string): void {
  const buttons = Array.from(host.querySelectorAll(`${scope} generic-button`)) as HTMLElement[];
  const button = buttons.find((item) => (item.textContent ?? '').trim() === text);
  if (!button) throw new Error(`No se encontró el botón "${text}" en ${scope}`);
  button.click();
}

describe('SkillDetailDrawerComponent · render', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('no renderiza el drawer si no hay skill seleccionada', () => {
    const { element } = renderDrawer(null);
    expect(element.querySelector('generic-drawer')).toBeNull();
  });

  it('renderiza el drawer con etiquetas, estado vacío de versiones y cierre', () => {
    const { component, element } = renderDrawer(sampleSkill(), [], true);
    const closed = vi.fn();
    component.closed.subscribe(closed);

    expect(element.querySelector('generic-drawer')).not.toBeNull();
    expect(element.querySelector('.drawer-body')?.textContent).toContain('Descripción');
    expect(element.querySelectorAll('.tags-row generic-badge')).toHaveLength(2);
    expect(element.querySelector('generic-empty-state')).not.toBeNull();

    const closeButton = element.querySelector('generic-drawer button[aria-label="Cerrar panel"]') as HTMLButtonElement;
    closeButton.click();

    expect(closed).toHaveBeenCalledTimes(1);
    expect(component.selectedVersion()).toBeNull();
    expect(component.showNewVersionForm()).toBe(false);
  });

  it('edita la metadata y toma la última versión como control de concurrencia', () => {
    const { fixture, component, element } = renderDrawer(sampleSkill(), [
      sampleVersion('v1', 'AVAILABLE', 2),
      sampleVersion('v2', 'AVAILABLE', 5)
    ]);
    const emitted: unknown[] = [];
    component.editMetadata.subscribe((event) => emitted.push(event));

    clickButtonByText(element, '.section-actions', 'Editar metadata');
    fixture.detectChanges();
    expect(component.showEditForm()).toBe(true);

    const form = element.querySelector('.meta-section .form-box') as HTMLElement;
    setNativeValue(form.querySelector('generic-input input') as HTMLInputElement, '  Nuevo Nombre  ');
    setNativeValue(form.querySelector('generic-textarea textarea') as HTMLTextAreaElement, '  Nueva descripción  ');
    setNativeValue(form.querySelector('generic-select select') as HTMLSelectElement, 'PUBLIC');
    clickButtonByText(form, '.box-actions', 'Guardar');
    fixture.detectChanges();

    expect(component.showEditForm()).toBe(false);
    expect(emitted).toEqual([
      {
        skillKey: 'k1',
        name: 'Nuevo Nombre',
        description: 'Nueva descripción',
        visibility: 'PUBLIC',
        ifMatch: '5'
      }
    ]);

    clickButtonByText(element, '.section-actions', 'Editar metadata');
    fixture.detectChanges();
    clickButtonByText(element.querySelector('.meta-section .form-box') as HTMLElement, '.box-actions', 'Cancelar');
    expect(component.showEditForm()).toBe(false);
  });

  it('clona la skill validando clave y nombre destino', () => {
    const { fixture, component, element } = renderDrawer(sampleSkill(), []);
    const emitted: unknown[] = [];
    component.cloneSkill.subscribe((event) => emitted.push(event));

    clickButtonByText(element, '.section-actions', 'Clonar');
    fixture.detectChanges();
    expect(component.showCloneForm()).toBe(true);

    const form = element.querySelector('.meta-section .form-box') as HTMLElement;
    const inputs = Array.from(form.querySelectorAll('generic-input input')) as HTMLInputElement[];

    clickButtonByText(form, '.box-actions', 'Clonar');
    expect(emitted).toEqual([]);

    setNativeValue(inputs[0], 'nueva-key');
    setNativeValue(inputs[1], 'Nuevo Nombre');
    clickButtonByText(form, '.box-actions', 'Clonar');
    fixture.detectChanges();

    expect(emitted).toEqual([{ skillKey: 'k1', newSkillKey: 'nueva-key', newName: 'Nuevo Nombre' }]);
    expect(component.showCloneForm()).toBe(false);
    expect(component.cloneTargetKey()).toBe('');
    expect(component.cloneTargetName()).toBe('');

    clickButtonByText(element, '.section-actions', 'Clonar');
    fixture.detectChanges();
    clickButtonByText(element.querySelector('.meta-section .form-box') as HTMLElement, '.box-actions', 'Cancelar');
    expect(component.showCloneForm()).toBe(false);
  });

  it('crea una nueva versión desde el formulario Markdown', () => {
    const { fixture, component, element } = renderDrawer(sampleSkill(), []);
    const emitted: unknown[] = [];
    component.createVersion.subscribe((event) => emitted.push(event));

    clickButtonByText(element, '.section-title-row', '+ Nueva Versión');
    fixture.detectChanges();
    expect(component.showNewVersionForm()).toBe(true);

    const form = element.querySelector('.versions-section .form-box') as HTMLElement;
    const textarea = form.querySelector('generic-textarea textarea') as HTMLTextAreaElement;

    clickButtonByText(form, '.box-actions', 'Guardar Nueva Versión');
    expect(emitted).toEqual([]);

    setNativeValue(textarea, '# contenido de la versión');
    clickButtonByText(form, '.box-actions', 'Guardar Nueva Versión');
    fixture.detectChanges();

    expect(emitted).toEqual([{ skillKey: 'k1', contentMarkdown: '# contenido de la versión' }]);
    expect(component.showNewVersionForm()).toBe(false);

    clickButtonByText(element, '.section-title-row', '+ Nueva Versión');
    fixture.detectChanges();
    clickButtonByText(element.querySelector('.versions-section .form-box') as HTMLElement, '.box-actions', 'Cancelar');
    expect(component.showNewVersionForm()).toBe(false);
  });

  it('renderiza cada estado de versión y dispara las transiciones disponibles', () => {
    const { component, element } = renderDrawer(sampleSkill(), [
      sampleVersion('review', 'UNDER_REVIEW'),
      sampleVersion('available', 'AVAILABLE'),
      sampleVersion('suspended', 'SUSPENDED'),
      sampleVersion('archived', 'ARCHIVED'),
      sampleVersion('disabled', 'DISABLED')
    ]);
    const emitted: unknown[] = [];
    component.transitionState.subscribe((event) => emitted.push(event));

    expect(element.querySelectorAll('.versions-list .version-card')).toHaveLength(5);

    setNativeValue(
      element.querySelector('.versions-section > generic-input input') as HTMLInputElement,
      'motivo de auditoría'
    );

    clickButtonByText(element, '.versions-list', 'Publicar (Disponible)');
    clickButtonByText(element, '.versions-list', 'Suspender');
    clickButtonByText(element, '.versions-list', 'Archivar');
    clickButtonByText(element, '.versions-list', 'Reactivar');

    expect(emitted).toEqual([
      { skillKey: 'k1', versionId: 'review', target: 'AVAILABLE', reason: 'motivo de auditoría' },
      { skillKey: 'k1', versionId: 'available', target: 'SUSPENDED', reason: 'motivo de auditoría' },
      { skillKey: 'k1', versionId: 'available', target: 'ARCHIVED', reason: 'motivo de auditoría' },
      { skillKey: 'k1', versionId: 'suspended', target: 'AVAILABLE', reason: 'motivo de auditoría' }
    ]);
  });

  it('clona una versión a una nueva clave y permite cancelar', () => {
    const { fixture, component, element } = renderDrawer(sampleSkill(), [sampleVersion('v1', 'AVAILABLE', 3)]);
    const emitted: unknown[] = [];
    component.cloneVersion.subscribe((event) => emitted.push(event));

    clickButtonByText(element, '.versions-list', 'Clonar versión');
    fixture.detectChanges();
    expect(component.showCloneVersionForm()).toBe(true);
    expect(component.cloneVersionTargetKey()).toBe('k1-v3-clone');

    const form = element.querySelector('.versions-list .version-card .form-box') as HTMLElement;
    const input = form.querySelector('generic-input input') as HTMLInputElement;

    setNativeValue(input, '');
    clickButtonByText(form, '.box-actions', 'Confirmar Clonado');
    expect(emitted).toEqual([]);

    setNativeValue(input, '  custom-key  ');
    clickButtonByText(form, '.box-actions', 'Confirmar Clonado');

    expect(emitted).toEqual([{ skillVersionId: 'v1', targetSkillKey: 'custom-key' }]);
    expect(component.showCloneVersionForm()).toBe(false);

    clickButtonByText(element, '.versions-list', 'Clonar versión');
    fixture.detectChanges();
    clickButtonByText(element.querySelector('.versions-list .version-card .form-box') as HTMLElement, '.box-actions', 'Cancelar');
    expect(component.showCloneVersionForm()).toBe(false);
  });

  it('no expone selección directa de versión: solo la acción de clonado fija la versión elegida', () => {
    const { component } = renderDrawer(sampleSkill(), [sampleVersion('v1', 'AVAILABLE')]);
    const version = sampleVersion('v1', 'AVAILABLE');

    expect((component as unknown as Record<string, unknown>)['onSelectVersion']).toBeUndefined();

    component.openCloneVersionForm(version);
    expect(component.selectedVersion()).toEqual(version);

    component.onClose();
    expect(component.selectedVersion()).toBeNull();
  });

  it('protege las acciones sin skill o sin motivo', () => {
    const { component } = renderDrawer(sampleSkill(), [sampleVersion('v1', 'AVAILABLE')]);

    const emitted: unknown[] = [];
    component.transitionState.subscribe((event) => emitted.push(event));
    component.onTransition('v1', 'SUSPENDED');
    expect(emitted).toEqual([]);

    component.onSubmitEdit();
    component.onSubmitClone();
    component.onSubmitNewVersion();
    component.onSubmitCloneVersion();
    expect(emitted).toEqual([]);

    const empty = renderDrawer(null);
    empty.component.onSubmitEdit();
    empty.component.onSubmitClone();
    empty.component.onSubmitNewVersion();
    empty.component.onTransition('v1', 'AVAILABLE');
    expect(empty.element.querySelector('generic-drawer')).toBeNull();
  });
});
