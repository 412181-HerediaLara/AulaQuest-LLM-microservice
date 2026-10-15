import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';

import type { ActivationPreview } from '../models/calibration.models';
import { ActivationPreviewComponent, LOCKED_CHALLENGE_TOOLTIP } from './activation-preview.component';

const preview = (overrides: Partial<ActivationPreview> = {}): ActivationPreview => ({
  previewToken: 'token-1',
  migrableChallengeIds: ['challenge-a', 'challenge-b'],
  lockedChallengeIds: ['challenge-locked'],
  ...overrides
});

function build(value: ActivationPreview | null = preview(), selected: readonly string[] = []) {
  const fixture = TestBed.createComponent(ActivationPreviewComponent);
  fixture.componentRef.setInput('preview', value);
  fixture.componentRef.setInput('selectedIds', selected);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
}

describe('ActivationPreviewComponent', () => {
  it('lista los desafíos migrables y bloqueados con su conteo', () => {
    const { element } = build();

    const migrables = element.querySelectorAll('[aria-label="Desafíos migrables"] li');
    expect(migrables).toHaveLength(2);
    expect(migrables[0]?.textContent).toContain('challenge-a');
    expect(element.querySelector('.wb-activation-preview__title')?.textContent).toContain('(2)');
    const locked = element.querySelectorAll('[aria-label="Desafíos bloqueados"] li');
    expect(locked).toHaveLength(1);
    expect(locked[0]?.textContent).toContain('challenge-locked');
    expect(locked[0]?.textContent).toContain(LOCKED_CHALLENGE_TOOLTIP);
  });

  it('no renderiza nada si no hay preview', () => {
    const { element } = build(null);

    expect(element.querySelector('.wb-activation-preview')).toBeNull();
  });

  it('marca el todo seleccionado y ofrece deseleccionar todos', () => {
    const { element } = build(preview(), ['challenge-a', 'challenge-b']);

    expect(element.querySelector('.wb-activation-preview__toggle-all')?.textContent).toContain('Deseleccionar todos');
  });

  it('usa el estado vacío cuando no hay desafíos migrables', () => {
    const { element } = build(preview({ migrableChallengeIds: [] }));

    expect(element.querySelector('generic-empty-state')?.textContent).toContain('Sin desafíos migrables');
    expect(element.querySelector('.wb-activation-preview__toggle-all')).toBeNull();
  });

  it('usa el estado vacío cuando no hay desafíos bloqueados', () => {
    const { element } = build(preview({ lockedChallengeIds: [] }));

    expect(element.querySelector('generic-empty-state')?.textContent).toContain('Sin desafíos bloqueados');
  });

  it('agrega un id a la selección y emite el cambio', () => {
    const { component } = build(preview(), []);
    const emitted: string[][] = [];
    component.selectionChange.subscribe((ids) => emitted.push([...ids]));

    component.toggle('challenge-a');

    expect(component.selectedIds()).toEqual(['challenge-a']);
    expect(emitted).toEqual([['challenge-a']]);
  });

  it('quita un id ya seleccionado', () => {
    const { component } = build(preview(), ['challenge-a', 'challenge-b']);

    component.toggle('challenge-a');

    expect(component.selectedIds()).toEqual(['challenge-b']);
  });

  it('ignora ids que no son migrables', () => {
    const { component } = build(preview(), []);

    component.toggle('challenge-locked');
    component.toggle('inexistente');

    expect(component.selectedIds()).toEqual([]);
  });

  it('ignora la interacción cuando el preview está obsoleto (409)', () => {
    const { fixture, component } = build(preview(), ['challenge-a']);
    fixture.componentRef.setInput('stale', true);
    fixture.detectChanges();

    component.toggle('challenge-b');
    component.toggleAll();

    expect(component.selectedIds()).toEqual(['challenge-a']);
  });

  it('marca la sección como obsoleta y deshabilita los checkboxes', () => {
    const { fixture, component, element } = build(preview(), []);
    fixture.componentRef.setInput('stale', true);
    fixture.detectChanges();

    expect(element.querySelector('.wb-activation-preview--stale')).not.toBeNull();
    expect(component.stale()).toBe(true);
  });

  it('selecciona todos los migrables con toggleAll', () => {
    const { component } = build(preview(), []);

    component.toggleAll();

    expect(component.selectedIds()).toEqual(['challenge-a', 'challenge-b']);
    expect(component.allSelected()).toBe(true);
  });

  it('deselecciona todos cuando ya estaban seleccionados', () => {
    const { component } = build(preview(), ['challenge-a', 'challenge-b']);

    component.toggleAll();

    expect(component.selectedIds()).toEqual([]);
  });

  it('reporta la selección de un id concreto', () => {
    const { component } = build(preview(), ['challenge-b']);

    expect(component.isSelected('challenge-b')).toBe(true);
    expect(component.isSelected('challenge-a')).toBe(false);
  });

  it('permite personalizar el tooltip de los bloqueados', () => {
    const { fixture, element } = build();
    fixture.componentRef.setInput('lockedTooltip', 'Personalizado');
    fixture.detectChanges();

    expect(element.querySelector('.wb-activation-preview__tooltip')?.textContent).toContain('Personalizado');
  });
});
