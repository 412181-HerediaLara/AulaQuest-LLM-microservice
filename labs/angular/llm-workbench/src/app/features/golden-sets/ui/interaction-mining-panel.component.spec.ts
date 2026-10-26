import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { EligibleInteraction } from '../models/golden-set.models';
import { InteractionMiningPanelComponent } from './interaction-mining-panel.component';

const interaction: EligibleInteraction = {
  interactionId: 'ei-1',
  interactionSummary: 'Pista sobre recursión',
  challengeId: 'ch-1',
  challengeName: 'Recursión básica'
};

function render(interactions: readonly EligibleInteraction[]): { fixture: ReturnType<typeof TestBed.createComponent<InteractionMiningPanelComponent>>; element: HTMLElement } {
  const fixture = TestBed.createComponent(InteractionMiningPanelComponent);
  fixture.componentRef.setInput('interactions', interactions);
  fixture.detectChanges();
  return { fixture, element: fixture.nativeElement as HTMLElement };
}

describe('InteractionMiningPanelComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('muestra el estado vacío sin interacciones', () => {
    const { element } = render([]);
    expect(element.textContent).toContain('0 interacciones elegibles');
    expect(element.querySelector('.interactions-list')).toBeNull();
  });

  it('lista las interacciones elegibles y emite la promoción seleccionada', () => {
    const { fixture, element } = render([interaction]);
    const promote = vi.fn();
    fixture.componentInstance.promote.subscribe(promote);

    expect(element.textContent).toContain('Recursión básica');
    expect(element.textContent).toContain('Pista sobre recursión');
    expect(element.querySelectorAll('.interaction-row')).toHaveLength(1);

    (element.querySelector('.interaction-row generic-button') as HTMLElement).click();
    expect(promote).toHaveBeenCalledWith(interaction);
  });
});
