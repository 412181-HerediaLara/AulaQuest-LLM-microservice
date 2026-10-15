import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { EMPTY, of, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { EvaluatorSkillApiService } from '../../skills/data-access/skill-api.service';
import { CalibrationApiService } from '../data-access/calibration-api.service';
import { CalibrationStore } from '../data-access/calibration-store';
import { ChallengeDraftComponent } from '../ui/challenge-draft.component';
import { HIERARCHICAL_PRECONDITION_MESSAGE, HierarchicalCalibrationComponent } from './hierarchical-calibration.component';

interface Options {
  active?: boolean;
  challenges?: readonly { id: string; title: string; status: string }[];
  loading?: boolean;
  error?: { detail?: string } | null;
  catalog?: readonly { skillKey: string; isActive?: boolean }[];
  catalogError?: boolean;
  run?: { rubricVersionId: string; goldenSetVersionId: string } | null;
  runError?: boolean;
}

function build(options: Options = {}) {
  const active = options.active ?? true;
  const challenges = options.challenges ?? [{ id: 'challenge-1', title: 'Calculadora', status: 'PUBLISHED' }];
  const getCalibrationRun = vi.fn(() =>
    options.runError ? throwError(() => new Error('boom')) : of(options.run === undefined ? { rubricVersionId: 'rub-1', goldenSetVersionId: 'set-1' } : options.run)
  );
  TestBed.configureTestingModule({
    providers: [
      { provide: WorkbenchContextStore, useValue: { courseId: () => 'course-1', mode: () => 'LIVE' } },
      {
        provide: EvaluatorSkillApiService,
        useValue: {
          getCatalog: vi.fn(() =>
            options.catalogError
              ? throwError(() => new Error('boom'))
              : of(options.catalog ?? [{ skillKey: 'clarity', isActive: true }])
          )
        }
      },
      { provide: CalibrationApiService, useValue: { getCalibrationRun } },
      {
        provide: CalibrationStore,
        useValue: {
          activeCalibration: signal(active ? { calibrationRunId: 'run-1' } : null),
          challenges: signal(challenges),
          loading: signal(options.loading ?? false),
          error: signal(options.error ?? null),
          loadActiveCalibration: () => EMPTY,
          loadCourseChallenges: () => EMPTY
        }
      }
    ]
  });
  TestBed.overrideComponent(ChallengeDraftComponent, { set: { imports: [], template: '' } });
  const fixture = TestBed.createComponent(HierarchicalCalibrationComponent);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, getCalibrationRun };
}

describe('HierarchicalCalibrationComponent', () => {
  it('bloquea la pantalla sin una calibración global activa (D-07)', () => {
    const { element } = build({ active: false });

    expect(element.querySelector('.wb-hierarchical__blocked')).not.toBeNull();
    expect(element.querySelector('.wb-hierarchical__blocked')?.textContent).toContain(HIERARCHICAL_PRECONDITION_MESSAGE);
    expect(element.querySelector('.wb-hierarchical__challenges')).toBeNull();
  });

  it('muestra el título por defecto y el badge de calibración activa', () => {
    const { element } = build();

    expect(element.querySelector('.wb-hierarchical__title')?.textContent).toContain('Subcalibración jerárquica');
    expect(element.querySelector('.wb-hierarchical__badge')?.textContent).toContain('Calibración global activa');
  });

  it('permite personalizar el título', () => {
    const { fixture, element } = build();
    fixture.componentRef.setInput('title', 'Subcalibración del desafío');
    fixture.detectChanges();

    expect(element.querySelector('.wb-hierarchical__title')?.textContent).toContain('Subcalibración del desafío');
  });

  it('lista los desafíos de la cohorte', () => {
    const { element } = build();

    const items = element.querySelectorAll('.wb-hierarchical__challenge');
    expect(items).toHaveLength(1);
    expect(items[0]?.textContent).toContain('Calculadora');
    expect(items[0]?.querySelector('.wb-hierarchical__tag')?.textContent).toContain('PUBLISHED');
  });

  it('selecciona un desafío y hereda rúbrica, Golden Set y skills activas', () => {
    const { fixture, component, element } = build();
    const selected: unknown[] = [];
    component.challengeSelected.subscribe((value) => selected.push(value));

    component.selectChallenge('challenge-1');
    fixture.detectChanges();

    expect(component.selectedChallengeId()).toBe('challenge-1');
    expect(selected).toEqual([{ id: 'challenge-1', title: 'Calculadora', status: 'PUBLISHED' }]);
    expect(element.querySelector('.wb-hierarchical__challenge--selected')).not.toBeNull();
    expect(element.querySelector('wb-challenge-draft')).not.toBeNull();
    expect(component.inheritedSelection()).toEqual({
      rubricVersionId: 'rub-1',
      goldenSetVersionId: 'set-1',
      skillKeys: ['clarity']
    });
  });

  it('excluye las skills inactivas al heredar', () => {
    const { component } = build({ catalog: [{ skillKey: 'clarity', isActive: true }, { skillKey: 'old', isActive: false }] });

    expect(component.inheritedSelection().skillKeys).toEqual(['clarity']);
  });

  it('ignora la selección de un desafío inexistente', () => {
    const { component, element } = build();
    component.selectChallenge('nope');
    expect(component.selectedChallengeId()).toBeNull();
    expect(element.querySelector('wb-challenge-draft')).toBeNull();
  });

  it('ignora la selección con la pantalla bloqueada', () => {
    const { component } = build({ active: false });

    component.selectChallenge('challenge-1');

    expect(component.selectedChallengeId()).toBeNull();
  });

  it('limpia la selección y emite el evento', () => {
    const { fixture, component, element } = build();
    const cleared = vi.fn();
    component.selectionCleared.subscribe(cleared);
    component.selectChallenge('challenge-1');
    fixture.detectChanges();

    component.clearSelection();
    fixture.detectChanges();

    expect(component.selectedChallengeId()).toBeNull();
    expect(cleared).toHaveBeenCalledOnce();
    expect(element.querySelector('wb-challenge-draft')).toBeNull();
  });

  it('muestra el estado vacío cuando el curso no tiene desafíos', () => {
    const { element } = build({ challenges: [] });

    expect(element.querySelector('.wb-hierarchical__empty')?.textContent).toContain('El curso no tiene desafíos.');
  });

  it('muestra el indicador de carga', () => {
    const { element } = build({ loading: true });

    expect(element.querySelector('.wb-hierarchical__loading')?.textContent).toContain('Cargando');
  });

  it('muestra el error cuando no hay desafío seleccionado', () => {
    const { element } = build({ error: { detail: 'No se pudo cargar la subcalibración.' } });

    expect(element.querySelector('.wb-hierarchical__error')?.textContent).toContain('No se pudo cargar la subcalibración.');
  });

  it('muestra el error del desafío seleccionado en el detalle', () => {
    const { fixture, component, element } = build({ error: { detail: 'Falló el overlay.' } });
    component.selectChallenge('challenge-1');
    fixture.detectChanges();

    expect(element.querySelector('.wb-hierarchical__detail .wb-hierarchical__error')?.textContent).toContain('Falló el overlay.');
  });

  it('deja el catálogo vacío si falla su carga', () => {
    const { component } = build({ catalogError: true });

    expect(component.skillCatalog()).toEqual([]);
  });

  it('tolera que falle la carga del contexto de la calibración base', () => {
    const { component } = build({ runError: true });

    expect(component.inheritedSelection().rubricVersionId).toBeNull();
  });

  it('no hereda nada si la corrida base no se encuentra', () => {
    const { component } = build({ run: null });

    expect(component.inheritedSelection().rubricVersionId).toBeNull();
    expect(component.inheritedSelection().goldenSetVersionId).toBeNull();
  });
});
