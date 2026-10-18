import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { PIPELINE, SCENARIOS } from '../../scenarios/demo-content';
import { ScenarioCardComponent } from './scenario-card.component';

describe('ScenarioCardComponent', () => {
  const render = (state: string, result: unknown = null) => {
    const fixture = TestBed.createComponent(ScenarioCardComponent);
    fixture.componentRef.setInput('scenario', SCENARIOS[4]);
    fixture.componentRef.setInput('index', 4);
    fixture.componentRef.setInput('state', state);
    fixture.componentRef.setInput('result', result);
    fixture.componentRef.setInput('step', PIPELINE[4]);
    fixture.componentRef.setInput('stepNumber', 5);
    fixture.detectChanges();
    return { component: fixture.componentInstance, el: fixture.nativeElement as HTMLElement };
  };

  it('numera el escenario y avisa si cambia datos', () => {
    const { el } = render('idle');

    expect(el.querySelector('h3')?.textContent).toContain('5. Evaluador caído');
    expect(el.textContent).toContain('restaura al terminar');
  });

  it('emite run al pedir ejecutar', () => {
    const { component } = render('idle');
    let runs = 0;
    component.run.subscribe(() => runs++);

    component.requestRun();

    expect(runs).toBe(1);
  });

  it('mientras corre no emite otro run: no duplica la operación', () => {
    const { component, el } = render('running');
    let runs = 0;
    component.run.subscribe(() => runs++);

    component.requestRun();

    expect(runs).toBe(0);
    expect(el.querySelector('article')?.getAttribute('aria-busy')).toBe('true');
  });

  it('muestra las comprobaciones y enlaza el paso que decidió', () => {
    const { component, el } = render('fail', {
      checks: [{ label: 'llegó SCORE_DEFERRED', ok: false }],
      calls: [{ method: 'POST', url: '/demo/kafka/publish', profile: 'kafka', status: 200, ms: 9, body: null, problem: null }],
    });
    let selected = '';
    component.stepSelected.subscribe(id => (selected = id));

    (el.querySelector('button.link') as HTMLButtonElement).click();

    expect(el.textContent).toContain('no cumple:');
    expect(component.mainStatus()).toBe(200);
    expect(selected).toBe('modelo');
  });
});
