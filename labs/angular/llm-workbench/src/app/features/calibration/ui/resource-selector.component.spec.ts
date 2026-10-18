import { TestBed } from '@angular/core/testing';
import { describe, expect, it, vi } from 'vitest';

import {
  RESOURCE_STATE_LABELS,
  ResourceSelectorComponent,
  type ResourceOption
} from './resource-selector.component';

const resource = (overrides: Partial<ResourceOption> = {}): ResourceOption => ({
  id: 'res-1',
  name: 'Rúbrica base',
  version: 2,
  state: 'PUBLISHED',
  ...overrides
});

function build(
  resources: readonly ResourceOption[] = [resource()],
  configure?: (c: ResourceSelectorComponent) => void,
  inheritedId: string | null = null
) {
  const fixture = TestBed.createComponent(ResourceSelectorComponent);
  fixture.componentRef.setInput('resources', resources);
  fixture.componentRef.setInput('inheritedId', inheritedId);
  configure?.(fixture.componentInstance);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
}

describe('ResourceSelectorComponent', () => {
  it('muestra el estado vacío cuando no hay recursos', () => {
    const { element } = build([]);

    expect(element.querySelector('generic-empty-state')).not.toBeNull();
    expect(element.querySelector('generic-radio-group')).toBeNull();
    expect(element.querySelector('.wb-resource-selector__legend')).not.toBeNull();
  });

  it('lista los recursos publicados con su versión y cantidad de casos', () => {
    const { element } = build([resource({ caseCount: 3 })]);

    const text = element.querySelector('.tpi-radio')?.textContent ?? '';
    expect(text).toContain('Rúbrica base · v2 · Publicada');
    expect(text).toContain('3 casos');
  });

  it('usa singular para un único caso', () => {
    const { component } = build([resource({ caseCount: 1 })]);

    expect(component.radioOptions()[0]?.description).toContain('1 caso');
    expect(component.radioOptions()[0]?.description).not.toContain('1 casos');
  });

  it('deshabilita los recursos que no están publicados con el motivo visible', () => {
    const { component } = build([resource({ state: 'DRAFT' })]);

    const option = component.options()[0];
    expect(option?.selectable).toBe(false);
    expect(option?.reason).toContain('Solo se pueden seleccionar recursos PUBLISHED');
    expect(component.radioOptions()[0]?.disabled).toBe(true);
  });

  it('deshabilita un recurso sin la cantidad mínima de casos', () => {
    const { component } = build([resource({ caseCount: 2 })], (c) => c.minCases.set(3));

    expect(component.options()[0]?.selectable).toBe(false);
    expect(component.options()[0]?.reason).toContain('Requiere al menos 3 casos (actual: 2)');
  });

  it('no puede verificar la cantidad de casos y lo informa', () => {
    const { component } = build([resource()], (c) => c.minCases.set(3));

    expect(component.options()[0]?.selectable).toBe(false);
    expect(component.options()[0]?.reason).toContain('No se pudo verificar la cantidad de casos');
  });

  it('considera seleccionable un recurso publicado cuando no hay mínimo', () => {
    const { component } = build([resource({ caseCount: undefined })]);

    expect(component.isSelectable(resource())).toBe(true);
    expect(component.options()[0]?.selectable).toBe(true);
  });

  it('marca el recurso heredado de la calibración global', () => {
    const { component } = build([resource({ id: 'res-1' })], undefined, 'res-1');

    expect(component.radioOptions()[0]?.description).toContain('De la calibración global');
  });

  it('emite el id del recurso seleccionado cuando es seleccionable', () => {
    const { component } = build();
    const selected = vi.fn();
    component.selected.subscribe(selected);

    component.selectId('res-1');

    expect(selected).toHaveBeenCalledWith('res-1');
  });

  it('ignora una selección vacía o de un recurso inexistente', () => {
    const { component } = build();
    const selected = vi.fn();
    component.selected.subscribe(selected);

    component.selectId(undefined);
    component.selectId('inexistente');

    expect(selected).not.toHaveBeenCalled();
  });

  it('no emite cuando el recurso no es seleccionable', () => {
    const { component } = build([resource({ state: 'SUPERSEDED' })]);
    const selected = vi.fn();
    component.selected.subscribe(selected);

    component.selectId('res-1');
    component.select(resource({ state: 'SUPERSEDED' }));

    expect(selected).not.toHaveBeenCalled();
  });

  it('traduce los estados conocidos y conserva los desconocidos', () => {
    const { component } = build();

    expect(component.stateLabel('PUBLISHED')).toBe(RESOURCE_STATE_LABELS.PUBLISHED);
    expect(component.stateLabel('DRAFT')).toBe('Borrador');
    expect(component.stateLabel('RARO')).toBe('RARO');
  });

  it('refleja la selección actual en las opciones', () => {
    const { component } = build([resource({ id: 'res-1' })], (c) => c.selectedId.set('res-1'));

    expect(component.options()[0]?.selected).toBe(true);
    expect(component.hasResources()).toBe(true);
  });

  it('usa el mensaje vacío personalizado', () => {
    const { element } = build([], (c) => c.emptyMessage.set('Sin nada que elegir.'));

    expect(element.querySelector('generic-empty-state')?.textContent).toContain('Sin nada que elegir.');
  });
});
