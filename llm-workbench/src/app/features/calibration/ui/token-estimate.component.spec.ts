import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';

import type { ContextBudgetEstimate } from '../../skills/models/skill.models';
import { TokenEstimateComponent } from './token-estimate.component';

const estimate = (overrides: Partial<ContextBudgetEstimate> = {}): ContextBudgetEstimate => ({
  model: 'gpt-4o',
  estimatedTokens: 1000,
  limitTokens: 16000,
  components: { golden_set_cases: 600, skill_clarity: 400 },
  exactTokenizer: true,
  withinLimit: true,
  ...overrides
});

function build(
  estimateValue: ContextBudgetEstimate | null = null,
  configure?: (c: TokenEstimateComponent) => void
) {
  const fixture = TestBed.createComponent(TokenEstimateComponent);
  fixture.componentRef.setInput('estimate', estimateValue);
  configure?.(fixture.componentInstance);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
}

describe('TokenEstimateComponent', () => {
  it('suma los tokens de skills adjuntas', () => {
    const { component } = build(null, (c) => c.skillTokens.set([100, 250, 50]));

    expect(component.skillsTotalTokens()).toBe(400);
  });

  it('calcula el total a partir de los componentes cuando no hay estimación', () => {
    const { component } = build(null, (c) => {
      c.systemPromptTokens.set(100);
      c.testCaseTokens.set(200);
      c.skillTokens.set([300]);
    });

    expect(component.totalTokens()).toBe(600);
  });

  it('prioriza los tokens estimados por el backend', () => {
    const { component } = build(estimate({ estimatedTokens: 9000 }), (c) => c.systemPromptTokens.set(100));

    expect(component.totalTokens()).toBe(9000);
  });

  it('clasifica el presupuesto en ok, advertencia y exceso', () => {
    expect(build(estimate({ estimatedTokens: 1000 })).component.tone()).toBe('ok');
    expect(build(estimate({ estimatedTokens: 9000 })).component.tone()).toBe('warning');
    expect(build(estimate({ estimatedTokens: 20000 })).component.tone()).toBe('danger');
  });

  it('respeta el límite de advertencia configurado', () => {
    const { component } = build(estimate({ estimatedTokens: 600 }), (c) => c.warningLimitTokens.set(500));

    expect(component.tone()).toBe('warning');
    expect(component.exceedsWarning()).toBe(true);
  });

  it('etiqueta cada tono', () => {
    expect(build(estimate({ estimatedTokens: 1000 })).component.statusLabel()).toBe('Dentro del presupuesto de contexto');
    expect(build(estimate({ estimatedTokens: 9000 })).component.statusLabel()).toBe('Cerca del límite de contexto');
    expect(build(estimate({ estimatedTokens: 20000 })).component.statusLabel()).toBe('Excede el límite de contexto');
  });

  it('deriva withinLimit cuando no hay estimación explícita', () => {
    const over = build(null, (c) => {
      c.hardLimitTokens.set(100);
      c.systemPromptTokens.set(200);
    });
    const under = build(null, (c) => {
      c.hardLimitTokens.set(1000);
      c.systemPromptTokens.set(200);
    });

    expect(over.component.withinLimit()).toBe(false);
    expect(under.component.withinLimit()).toBe(true);
  });

  it('usa withinLimit de la estimación cuando existe', () => {
    const { component } = build(estimate({ estimatedTokens: 99999, withinLimit: true }));

    expect(component.withinLimit()).toBe(true);
  });

  it('calcula el margen restante sin bajar de cero', () => {
    expect(build(estimate({ estimatedTokens: 1000 })).component.headroomTokens()).toBe(15000);
    expect(build(estimate({ estimatedTokens: 20000 })).component.headroomTokens()).toBe(0);
  });

  it('calcula la proporción usada y la acota', () => {
    const half = build(estimate({ estimatedTokens: 500 }), (c) => c.warningLimitTokens.set(1000));
    expect(half.component.usedRatio()).toBe(0.5);
    expect(half.component.percentUsed()).toBe(50);

    const over = build(estimate({ estimatedTokens: 4000 }), (c) => c.warningLimitTokens.set(1000));
    expect(over.component.usedRatio()).toBe(1);
    expect(over.component.percentUsed()).toBe(100);
  });

  it('devuelve proporción cero con un límite no positivo', () => {
    const { component } = build(null, (c) => c.warningLimitTokens.set(0));

    expect(component.usedRatio()).toBe(0);
    expect(component.percentUsed()).toBe(0);
  });

  it('desglosa los componentes del backend con etiquetas humanas', () => {
    const { component } = build(estimate());

    expect(component.components()).toEqual([
      { key: 'golden_set_cases', label: 'Casos del Golden Set', tokens: 600 },
      { key: 'skill_clarity', label: 'Skill: clarity', tokens: 400 }
    ]);
  });

  it('usa el desglose por defecto cuando no hay estimación', () => {
    const { component } = build(null, (c) => {
      c.systemPromptTokens.set(10);
      c.testCaseTokens.set(20);
      c.skillTokens.set([30]);
    });

    expect(component.components()).toEqual([
      { key: 'system', label: 'Prompt de sistema', tokens: 10 },
      { key: 'case', label: 'Caso de prueba', tokens: 20 },
      { key: 'skills', label: 'Skills adjuntas', tokens: 30 }
    ]);
  });

  it('formatea los tokens en es-AR', () => {
    const { component } = build();

    expect(component.formatTokens(16000)).toBe('16.000');
  });

  it('renderiza la advertencia y el exceso con su callout', () => {
    const warning = build(estimate({ estimatedTokens: 9000 }));
    expect(warning.element.querySelector('generic-callout')?.textContent).toContain('límite de advertencia');

    const danger = build(estimate({ estimatedTokens: 20000 }));
    expect(danger.element.querySelector('generic-callout')?.textContent).toContain('excede el límite máximo');
  });

  it('renderiza el total y los límites en el pie', () => {
    const { element } = build(estimate({ estimatedTokens: 1000 }));

    expect(element.querySelector('.wb-token-estimate__total')?.textContent).toContain('1.000');
    expect(element.querySelector('.wb-token-estimate__limits')?.textContent).toContain('16.000');
  });
});
