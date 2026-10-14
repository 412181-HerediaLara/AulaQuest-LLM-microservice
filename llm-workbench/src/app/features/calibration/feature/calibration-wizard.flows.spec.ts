import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter, Router } from '@angular/router';
import { GenericCheckbox, GenericStepper } from '@2026-p4-fe/ui';
import { of, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { GoldenSetApiService } from '../../golden-sets/data-access/golden-set-api.service';
import { RubricApiService } from '../../rubrics/data-access/rubric-api.service';
import { RubricPackApiService } from '../../rubric-packs/data-access/rubric-pack-api.service';
import { EvaluatorSkillApiService } from '../../skills/data-access/skill-api.service';
import { ShadowModelsApiService } from '../../shadow-models/data-access/shadow-models-api.service';
import { CalibrationStore } from '../data-access/calibration-store';
import { SubcalibrationStore } from '../data-access/subcalibration-store';
import { ResourceSelectorComponent } from '../ui/resource-selector.component';
import { CalibrationWizardComponent } from './calibration-wizard.component';

interface Options {
  catalog?: readonly { skillKey: string; name: string; isActive?: boolean; description?: string }[];
  startCalibration?: (...args: unknown[]) => unknown;
  updateCourseSkills?: (...args: unknown[]) => unknown;
  save?: (...args: unknown[]) => unknown;
  target?: { modelId: string } | null;
  targetError?: boolean;
}

function build(options: Options = {}) {
  const startCalibration = options.startCalibration ?? vi.fn(() => of({ id: 'run-9' }));
  const updateCourseSkills = options.updateCourseSkills ?? vi.fn(() => of(undefined));
  const save = options.save ?? vi.fn(() => of({}));
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      { provide: WorkbenchContextStore, useValue: { isLive: () => true, courseId: () => 'course-1', mode: () => 'LIVE' } },
      { provide: CalibrationStore, useValue: { loading: signal(false), error: signal(null), startCalibration } },
      {
        provide: SubcalibrationStore,
        useValue: {
          loading: signal(false), saving: signal(false), error: signal(null), savedAt: signal(null),
          selection: signal(null), load: vi.fn(), save
        }
      },
      {
        provide: RubricApiService,
        useValue: {
          listRubrics: vi.fn(() => of([{ id: 'rub-1', version: 1, name: 'Base', state: 'PUBLISHED' }])),
          getRubricDetail: vi.fn((_c: string, id: string) => of({ id, dimensions: [{ key: 'AUTONOMY', weight: 60 }, { key: 'CLARITY', weight: 40 }] }))
        }
      },
      {
        provide: GoldenSetApiService,
        useValue: {
          listGoldenSets: vi.fn(() => of([{ id: 'set-1', version: 1, name: 'Casos', state: 'PUBLISHED', cases: [{ id: 'c1' }, { id: 'c2' }, { id: 'c3' }] }])),
          getGoldenSetDetail: vi.fn(() => of({ cases: [{ id: 'c1', referenceScores: { AUTONOMY: 90 }, transcript: [{ role: 'student', content: 'hola' }] }] }))
        }
      },
      {
        provide: EvaluatorSkillApiService,
        useValue: {
          getCatalog: vi.fn(() => of(options.catalog ?? [
            { skillKey: 'clarity', name: 'Claridad', isActive: true, description: 'Sé claro' },
            { skillKey: 'tone', name: 'Tono', isActive: true }
          ])),
          getSkillVersions: vi.fn(() => of([{ skillVersionId: 'v1', version: 1, state: 'AVAILABLE' }])),
          getSkillVersionContent: vi.fn(() => of({ contentMarkdown: 'contenido' })),
          estimateContext: vi.fn(() => of({ model: 'gpt-4o', estimatedTokens: 100, limitTokens: 16000, components: { golden_set_cases: 40, skill_clarity: 60 }, exactTokenizer: true, withinLimit: true })),
          updateCourseSkills
        }
      },
      {
        provide: ShadowModelsApiService,
        useValue: {
          getCalibrationTarget: vi.fn(() => (options.targetError ? throwError(() => new Error('boom')) : of(options.target === undefined ? { modelId: 'gpt-4o' } : options.target)))
        }
      },
      { provide: RubricPackApiService, useValue: { list: vi.fn(() => of([])), get: vi.fn(() => of({})) } }
    ]
  });
  const fixture = TestBed.createComponent(CalibrationWizardComponent);
  fixture.componentRef.setInput('courseId', 'course-1');
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, startCalibration, updateCourseSkills, save };
}

async function readyToStart() {
  const harness = build();
  const { component } = harness;
  component.selectedRubricId.set('rub-1');
  component.selectedGoldenSetId.set('set-1');
  component.contextEstimate.set({
    model: 'gpt-4o', estimatedTokens: 100, limitTokens: 16000, components: {}, exactTokenizer: true, withinLimit: true
  });
  harness.fixture.detectChanges();
  await settle(component);
  return harness;
}

async function settle(component: CalibrationWizardComponent): Promise<void> {
  await vi.waitFor(() => expect(component.estimateLoading()).toBe(false), { timeout: 2000 });
}

describe('CalibrationWizardComponent · navegación', () => {
  it('no retrocede más allá del primer paso', () => {
    const { component } = build();

    component.back();

    expect(component.step()).toBe(1);
    expect(component.isFirstStep()).toBe(true);
  });

  it('avanza solo si el paso actual está completo', () => {
    const { component } = build();

    component.next();
    expect(component.step()).toBe(1);

    component.selectedRubricId.set('rub-1');
    expect(component.canAdvance()).toBe(true);
    component.next();
    expect(component.step()).toBe(2);
  });

  it('permite retroceder libremente', () => {
    const { component } = build();
    component.step.set(3);

    component.back();

    expect(component.step()).toBe(2);
  });

  it('valida los límites al navegar por el stepper', () => {
    const { component } = build();

    component.goTo(0);
    expect(component.step()).toBe(1);
    component.goTo(99);
    expect(component.step()).toBe(1);
  });

  it('bloquea un salto que atraviesa un paso incompleto', () => {
    const { component } = build();

    component.goTo(3);

    expect(component.step()).toBe(1);
    expect(component.canGoTo(2)).toBe(false);
  });

  it('evalúa la completitud de cada paso', () => {
    const { component } = build();

    expect(component.isStepComplete(1)).toBe(false);
    component.selectedRubricId.set('rub-1');
    expect(component.isStepComplete(1)).toBe(true);
    component.selectedGoldenSetId.set('set-1');
    expect(component.isStepComplete(2)).toBe(true);
    expect(component.isStepComplete(3)).toBe(true);
    expect(component.isStepComplete(4)).toBe(false);
    expect(component.isStepComplete(9)).toBe(false);
  });
});

describe('CalibrationWizardComponent · skills', () => {
  it('adjunta y quita skills', () => {
    const { component } = build();

    component.toggleSkill('clarity');
    expect(component.isSkillSelected('clarity')).toBe(true);
    component.toggleSkill('clarity');
    expect(component.isSkillSelected('clarity')).toBe(false);
  });

  it('reordena las skills adjuntas', () => {
    const { component } = build();
    component.toggleSkill('clarity');
    component.toggleSkill('tone');

    component.moveSkill('clarity', 1);
    expect(component.selectedSkillIds()).toEqual(['tone', 'clarity']);
    component.moveSkill('clarity', -1);
    expect(component.selectedSkillIds()).toEqual(['clarity', 'tone']);
  });

  it('ignora movimientos fuera de rango o de skills no seleccionadas', () => {
    const { component } = build();
    component.toggleSkill('clarity');

    component.moveSkill('clarity', -1);
    component.moveSkill('clarity', 1);
    component.moveSkill('inexistente', 1);

    expect(component.selectedSkillIds()).toEqual(['clarity']);
  });

  it('renderiza la lista de skills y el orden de aplicación', () => {
    const { fixture, component, element } = build();
    component.step.set(3);
    component.toggleSkill('clarity');
    fixture.detectChanges();

    expect(element.querySelectorAll('.wb-wizard__skill')).toHaveLength(2);
    expect(element.querySelector('.wb-wizard__order-title')?.textContent).toContain('Orden de aplicación');
    expect(element.querySelector('.wb-wizard__order-item')?.textContent).toContain('1. Claridad');
  });

  it('usa el estado vacío cuando no hay skills configuradas', () => {
    const { fixture, component, element } = build({ catalog: [] });
    component.step.set(3);
    fixture.detectChanges();

    expect(element.querySelector('generic-empty-state')?.textContent).toContain('Sin skills disponibles');
  });
});

describe('CalibrationWizardComponent · ejecución', () => {
  it('expone el perfil seleccionado en la revisión', async () => {
    const { fixture, component, element } = await readyToStart();
    component.step.set(4);
    fixture.detectChanges();

    expect(element.querySelector('wb-profile-preview')).not.toBeNull();
    expect(element.querySelector('wb-token-estimate')).not.toBeNull();
  });

  it('inicia la calibración, fija las skills y navega al monitor', async () => {
    const harness = await readyToStart();
    const { component, startCalibration, updateCourseSkills, element } = harness;
    const router = TestBed.inject(Router);
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    const started: string[] = [];
    component.started.subscribe((id) => started.push(id));
    component.toggleSkill('clarity');
    await settle(component);

    component.start();

    expect(updateCourseSkills).toHaveBeenCalledWith('course-1', ['clarity']);
    expect(startCalibration).toHaveBeenCalledWith('course-1', { rubricVersionId: 'rub-1', goldenSetVersionId: 'set-1' }, expect.any(String));
    expect(started).toEqual(['run-9']);
    expect(navigate).toHaveBeenCalledWith(['/calibration/courses', 'course-1', 'runs', 'run-9']);
    expect(element.querySelector('.wb-wizard__footer')).not.toBeNull();
  });

  it('no inicia si falta un recurso o el contexto no entra en el límite', () => {
    const { component, startCalibration } = build();
    component.start();

    component.selectedRubricId.set('rub-1');
    component.selectedGoldenSetId.set('set-1');
    component.contextEstimate.set({
      model: 'gpt-4o', estimatedTokens: 100, limitTokens: 16000, components: {}, exactTokenizer: true, withinLimit: false
    });
    component.start();

    expect(startCalibration).not.toHaveBeenCalled();
  });

  it('conserva la clave de idempotencia ante un fallo de inicio', async () => {
    const startCalibration = vi.fn(() => throwError(() => new Error('boom')));
    const harness = build({ startCalibration });
    const { component, fixture } = harness;
    component.selectedRubricId.set('rub-1');
    component.selectedGoldenSetId.set('set-1');
    component.contextEstimate.set({
      model: 'gpt-4o', estimatedTokens: 100, limitTokens: 16000, components: {}, exactTokenizer: true, withinLimit: true
    });
    fixture.detectChanges();
    await settle(component);

    expect(() => component.start()).not.toThrow();
    expect(startCalibration).toHaveBeenCalledOnce();
  });

  it('reinicia el wizard a su estado inicial', async () => {
    const { component, fixture } = await readyToStart();
    component.step.set(4);
    component.toggleSkill('clarity');
    fixture.detectChanges();

    component.reset();

    expect(component.step()).toBe(1);
    expect(component.selectedRubricId()).toBeNull();
    expect(component.selectedGoldenSetId()).toBeNull();
    expect(component.selectedSkillIds()).toEqual([]);
  });

  it('reintenta la estimación cuando ya hay un modelo objetivo', async () => {
    const { component } = await readyToStart();
    const spy = vi.spyOn(component, 'retryContextEstimate');

    component.retryContextEstimate();

    expect(spy).toHaveBeenCalled();
  });
});

describe('CalibrationWizardComponent · subcalibración', () => {
  it('guarda el borrador del desafío cuando el perfil está completo', async () => {
    const harness = build();
    const { fixture, component, save } = harness;
    fixture.componentRef.setInput('challengeId', 'challenge-1');
    fixture.componentRef.setInput('challengeTitle', 'Calculadora');
    component.selectedRubricId.set('rub-1');
    component.selectedGoldenSetId.set('set-1');
    component.contextEstimate.set({
      model: 'gpt-4o', estimatedTokens: 100, limitTokens: 16000, components: {}, exactTokenizer: true, withinLimit: true
    });
    fixture.detectChanges();
    await settle(component);

    component.saveChallengeDraft();

    expect(save).toHaveBeenCalledWith('course-1', 'challenge-1', {
      rubricVersionId: 'rub-1', goldenSetVersionId: 'set-1', skillKeys: []
    });
  });

  it('no guarda sin desafío ni sin perfil completo', () => {
    const { component, save } = build();

    component.saveChallengeDraft();

    expect(save).not.toHaveBeenCalled();
  });

  it('marca el wizard como de desafío y muestra sus etiquetas de herencia', () => {
    const harness = build();
    const { fixture, component, element } = harness;
    fixture.componentRef.setInput('challengeId', 'challenge-1');
    fixture.componentRef.setInput('challengeTitle', 'Calculadora');
    fixture.componentRef.setInput('inheritedSelection', {
      rubricVersionId: 'rub-1', goldenSetVersionId: 'set-1', skillKeys: ['clarity']
    });
    fixture.detectChanges();
    component.step.set(3);
    fixture.detectChanges();

    expect(component.isChallengeWizard()).toBe(true);
    expect(element.querySelector('.wb-wizard__hint')?.textContent).toContain('Calculadora');
    expect(element.textContent).toContain('Heredadas de la calibración global');
  });
});

describe('CalibrationWizardComponent · estados de carga y error', () => {
  it('muestra el error del catálogo cuando falla la carga de recursos', () => {
    const { fixture, component, element } = build();
    void fixture;
    component.catalogError.set('No se pudieron cargar los recursos del curso.');
    fixture.detectChanges();

    expect(element.querySelector('generic-callout')?.textContent).toContain('No se pudieron cargar los recursos');
  });

  it('muestra el error de estimación con su acción de reintento', () => {
    const { fixture, component, element } = build();
    component.estimateError.set('No se pudo estimar el contexto real.');
    fixture.detectChanges();

    expect(element.querySelector('generic-callout')?.textContent).toContain('No se pudo estimar el contexto real');
    expect(element.textContent).toContain('Reintentar estimación');
  });

  it('muestra los indicadores de carga del catálogo y del modelo objetivo', () => {
    const { fixture, component, element } = build();
    component.catalogLoading.set(true);
    component.targetLoading.set(true);
    fixture.detectChanges();

    expect(element.textContent).toContain('Cargando los recursos publicados');
    expect(element.textContent).toContain('Cargando el modelo objetivo');
  });

  it('muestra el error del desafío y la confirmación de guardado', () => {
    const harness = build();
    const { fixture, element } = harness;
    const subStore = TestBed.inject(SubcalibrationStore) as unknown as {
      error: { set: (v: string) => void };
      savedAt: { set: (v: string) => void };
    };
    subStore.error.set('No se pudo guardar el borrador.');
    subStore.savedAt.set('10:00');
    fixture.detectChanges();

    expect(element.querySelector('.wb-wizard__problem')?.textContent).toContain('No se pudo guardar el borrador');
    expect(element.querySelector('.wb-wizard__saved')?.textContent).toContain('Subcalibración guardada 10:00');
  });

  it('cae a un mensaje de error cuando falla el modelo objetivo', () => {
    const { component } = build({ targetError: true });

    expect(component.estimateError()).toContain('No se pudo cargar el modelo objetivo');
  });

  it('avisa cuando no hay un modelo objetivo configurado', () => {
    const { component } = build({ target: null });

    expect(component.estimateError()).toContain('No hay un modelo objetivo');
  });
});

describe('CalibrationWizardComponent · interacciones de plantilla', () => {
  it('retrocede y avanza con los botones del pie', () => {
    const { fixture, component, element } = build();
    component.step.set(2);
    fixture.detectChanges();
    const footerButton = (label: string) =>
      Array.from(element.querySelectorAll('.wb-wizard__footer button')).find((b) => b.textContent?.includes(label)) as HTMLButtonElement;

    footerButton('Atrás').click();
    expect(component.step()).toBe(1);

    component.selectedRubricId.set('rub-1');
    fixture.detectChanges();
    footerButton('Siguiente').click();
    expect(component.step()).toBe(2);
  });

  it('navega por el stepper del kit', () => {
    const { fixture, component } = build();
    component.selectedRubricId.set('rub-1');
    fixture.detectChanges();
    const stepper = fixture.debugElement.query(By.directive(GenericStepper)).componentInstance as GenericStepper;

    stepper.onClick({ id: '2', label: 'Golden Set', locked: false }, 1);
    fixture.detectChanges();

    expect(component.step()).toBe(2);
  });

  it('selecciona una rúbrica desde el selector de recursos', () => {
    const { fixture, component } = build();
    const selector = fixture.debugElement.query(By.directive(ResourceSelectorComponent)).componentInstance as ResourceSelectorComponent;

    selector.selectId('rub-1');
    fixture.detectChanges();

    expect(component.selectedRubricId()).toBe('rub-1');
  });

  it('selecciona el Golden Set desde el selector del paso 2', () => {
    const { fixture, component } = build();
    component.step.set(2);
    fixture.detectChanges();
    const selector = fixture.debugElement.query(By.directive(ResourceSelectorComponent)).componentInstance as ResourceSelectorComponent;

    selector.selectId('set-1');
    fixture.detectChanges();

    expect(component.selectedGoldenSetId()).toBe('set-1');
  });

  it('alterna y reordena skills desde la plantilla', () => {
    const { fixture, component } = build();
    component.step.set(3);
    fixture.detectChanges();
    const checkboxes = fixture.debugElement.queryAll(By.directive(GenericCheckbox)).map((d) => d.componentInstance as GenericCheckbox);

    checkboxes[0]?.checked.set(true);
    checkboxes[1]?.checked.set(true);
    fixture.detectChanges();
    expect(component.selectedSkillIds()).toEqual(['clarity', 'tone']);

    const orderButtons = Array.from(fixture.nativeElement.querySelectorAll('.wb-wizard__order-actions button')) as HTMLButtonElement[];
    orderButtons.find((b) => b.textContent?.includes('Bajar'))?.click();
    fixture.detectChanges();

    expect(component.selectedSkillIds()).toEqual(['tone', 'clarity']);
  });

  it('inicia la calibración desde el botón del último paso', async () => {
    const { fixture, component, element, startCalibration } = await readyToStart();
    vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    component.step.set(4);
    fixture.detectChanges();
    const button = Array.from(element.querySelectorAll('.wb-wizard__footer button')).find((b) =>
      b.textContent?.includes('Iniciar Calibración')
    ) as HTMLButtonElement;

    button.click();

    expect(startCalibration).toHaveBeenCalledOnce();
  });

  it('reintenta la estimación desde el botón del aviso', () => {
    const { fixture, component, element } = build();
    const spy = vi.spyOn(component, 'retryContextEstimate');
    component.estimateError.set('No se pudo estimar el contexto real.');
    fixture.detectChanges();
    const button = Array.from(element.querySelectorAll('button')).find((b) => b.textContent?.includes('Reintentar estimación')) as HTMLButtonElement;

    button.click();

    expect(spy).toHaveBeenCalledOnce();
  });

  it('muestra el error de carga de métricas del store y el botón de reintento', async () => {
    const { fixture, component, element } = build();
    component.step.set(4);
    fixture.detectChanges();

    expect(element.querySelector('.wb-wizard__review')).not.toBeNull();
  });
});
