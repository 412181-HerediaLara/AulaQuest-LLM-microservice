import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type { GoldenSetCaseDetail } from '../models/golden-set.models';
import { CaseFormDialogComponent } from './case-form-dialog.component';

function build(actorId = 'teacher-1'): { fixture: ReturnType<typeof TestBed.createComponent<CaseFormDialogComponent>>; component: CaseFormDialogComponent; element: HTMLElement } {
  TestBed.configureTestingModule({
    imports: [CaseFormDialogComponent],
    providers: [{ provide: WorkbenchContextStore, useValue: { actorId: () => actorId } }]
  });
  const fixture = TestBed.createComponent(CaseFormDialogComponent);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
}

function saveButton(element: HTMLElement): HTMLButtonElement {
  const buttons = element.querySelectorAll('.dialog-actions generic-button button');
  return buttons[buttons.length - 1] as HTMLButtonElement;
}

describe('CaseFormDialogComponent', () => {
  afterEach(() => {
    TestBed.resetTestingModule();
    vi.unstubAllGlobals();
  });

  it('starts with blank reference scores and requires teacher input before saving', () => {
    const { fixture, component } = build();
    const save = vi.fn();
    component.save.subscribe(save);

    expect(component.autonomy()).toBeNull();
    expect(component.clarity()).toBeNull();
    expect(component.compliance()).toBeNull();
    expect(component.efficiency()).toBeNull();
    expect(component.progression()).toBeNull();
    expect(component.standardScoresComplete()).toBe(false);
    expect(component.challenge()).toBe('');
    component.onSubmit();
    expect(save).not.toHaveBeenCalled();
    fixture.destroy();
  });

  it('renderiza las cinco dimensiones estándar y la preview vacía', () => {
    const { element } = build();
    expect(element.querySelector('.custom-dimension-scores')).toBeNull();
    expect(element.textContent).toContain('Puntajes de Referencia');
    expect(element.querySelector('.transcript-preview')).toBeNull();
  });

  it('parsea una conversación válida y muestra la vista previa con roles', () => {
    const { fixture, component, element } = build();
    component.onConversationChange('ESTUDIANTE: ¿Cómo empiezo?\nTUTOR: ¿Qué datos tenés?');
    fixture.detectChanges();

    expect(component.parseError()).toBeNull();
    expect(component.transcript()).toHaveLength(2);
    expect(component.canSave()).toBe(true);
    const preview = element.querySelector('.transcript-preview');
    expect(preview).not.toBeNull();
    expect(preview?.textContent).toContain('2 mensajes');
    expect(preview?.querySelectorAll('.preview-message')).toHaveLength(2);
    expect(preview?.querySelector('.student-message')).not.toBeNull();
  });

  it('acepta alias de roles y continúa líneas de continuación', () => {
    const { component } = build();
    component.onConversationChange('ALUMNO: primera parte\ncontinuación de la duda\nASISTENTE: respuesta del bot');
    expect(component.parseError()).toBeNull();
    expect(component.transcript()[0]).toEqual({ role: 'STUDENT', content: 'primera parte\ncontinuación de la duda' });
    expect(component.transcript()[1]).toEqual({ role: 'TUTOR', content: 'respuesta del bot' });
  });

  it.each([
    ['una línea sin prefijo válido', 'hola mundo\nTUTOR: hola', 'debe comenzar con ESTUDIANTE: o TUTOR:'],
    ['un mensaje sin texto', 'ESTUDIANTE: \nTUTOR: hola', 'Falta el texto del mensaje en la línea 1.'],
    ['menos de dos mensajes', 'ESTUDIANTE: solo uno', 'Agregá al menos dos mensajes'],
    ['sin turno del tutor', 'ESTUDIANTE: uno\nESTUDIANTE: dos', 'debe incluir mensajes del estudiante y del tutor']
  ])('marca error de parseo ante %s', (_label, input, expected) => {
    const { fixture, component, element } = build();
    component.onConversationChange(input);
    fixture.detectChanges();

    expect(component.parseError()).toContain(expected);
    expect(component.canSave()).toBe(false);
    expect(element.querySelector('.dialogue-section generic-callout[role="alert"]')).not.toBeNull();
  });

  it('carga el ejemplo de conversación y lo refleja en el estado', () => {
    const { fixture, component } = build();
    component.useConversationExample();
    fixture.detectChanges();

    expect(component.conversation()).toBe(component.conversationExample);
    expect(component.transcript().length).toBeGreaterThanOrEqual(2);
    expect(component.parseError()).toBeNull();
  });

  it('ignora líneas en blanco entre mensajes', () => {
    const { component } = build();
    component.onConversationChange('ESTUDIANTE: uno\n\n   \nTUTOR: dos');
    expect(component.parseError()).toBeNull();
    expect(component.transcript()).toHaveLength(2);
  });

  it('copia el prompt y publica confirmación; cae a mensaje manual si falla', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    vi.stubGlobal('navigator', { clipboard: { writeText } });
    const { fixture, component } = build();

    await component.copyConversationPrompt();
    fixture.detectChanges();
    expect(writeText).toHaveBeenCalledWith(component.conversationPrompt());
    expect(component.copyMessage()).toContain('Prompt copiado');
    expect(fixture.nativeElement.querySelector('.copy-message')?.textContent).toContain('Prompt copiado');

    writeText.mockRejectedValueOnce(new Error('sin permiso'));
    await component.copyConversationPrompt();
    expect(component.copyMessage()).toContain('No se pudo copiar');
  });

  it('usa el placeholder cuando el desafío está vacío en el prompt', () => {
    const { component } = build();
    expect(component.conversationPrompt()).toContain('[EL DOCENTE DESCRIBE AQUÍ EL DESAFÍO');

    component.challenge.set('  Recursión  ');
    expect(component.conversationPrompt()).toContain('Recursión');
    expect(component.conversationPrompt()).not.toContain('[EL DOCENTE');
  });

  it('habilita Guardar solo cuando los puntajes estándar están completos', () => {
    const { fixture, component, element } = build();
    component.useConversationExample();
    component.challenge.set('Desafío');
    fixture.detectChanges();

    expect(component.dimensionKeys().length).toBe(0);
    expect(saveButton(element).disabled).toBe(true);

    component.autonomy.set(80);
    component.clarity.set(80);
    component.compliance.set(80);
    component.efficiency.set(80);
    fixture.detectChanges();
    expect(saveButton(element).disabled).toBe(true);

    component.progression.set(80);
    fixture.detectChanges();
    expect(saveButton(element).disabled).toBe(false);
  });

  it('habilita Guardar solo cuando los puntajes de dimensión del pack están completos', () => {
    const { fixture, component, element } = build();
    fixture.componentRef.setInput('dimensionKeys', ['FOCO', 'RIGOR']);
    component.useConversationExample();
    component.challenge.set('Desafío');
    fixture.detectChanges();

    expect(saveButton(element).disabled).toBe(true);

    component.updateCustomScore('FOCO', 70);
    fixture.detectChanges();
    expect(saveButton(element).disabled).toBe(true);

    component.updateCustomScore('RIGOR', 90);
    fixture.detectChanges();
    expect(saveButton(element).disabled).toBe(false);
  });

  it('emite un caso completo por la rama de puntajes estándar', () => {
    const { fixture, component } = build();
    const save = vi.fn();
    component.save.subscribe(save);

    component.useConversationExample();
    component.challenge.set('Desafío de prueba');
    component.autonomy.set(80);
    component.clarity.set(81);
    component.compliance.set(82);
    component.efficiency.set(83);
    component.progression.set(84);
    expect(component.standardScoresComplete()).toBe(true);

    component.onSubmit();

    expect(save).toHaveBeenCalledTimes(1);
    expect(save.mock.calls[0][0]).toMatchObject({
      caseId: null,
      input: {
        author: 'teacher-1',
        challengeContext: { statement: 'Desafío de prueba' },
        referenceScores: { AUTONOMY: 80, CLARITY: 81, COMPLIANCE: 82, EFFICIENCY: 83, PROGRESSION: 84 }
      }
    });
    fixture.destroy();
  });

  it('rechaza puntajes estándar incompletos o fuera de rango', () => {
    const { component } = build();
    const save = vi.fn();
    component.save.subscribe(save);
    component.useConversationExample();
    component.challenge.set('Desafío');
    component.autonomy.set(80);

    component.onSubmit();
    expect(save).not.toHaveBeenCalled();

    component.autonomy.set(101);
    component.clarity.set(50);
    component.compliance.set(50);
    component.efficiency.set(50);
    component.progression.set(50.5);
    expect(component.standardScoresComplete()).toBe(false);
    component.onSubmit();
    expect(save).not.toHaveBeenCalled();
  });

  it('gestiona puntajes de dimensión del pack y emite el caso corregido', () => {
    const { fixture, component, element } = build();
    fixture.componentRef.setInput('dimensionKeys', ['FOCO', 'RIGOR']);
    fixture.detectChanges();
    const save = vi.fn();
    component.save.subscribe(save);

    expect(element.querySelector('.custom-dimension-scores')).not.toBeNull();
    expect(component.customScoresComplete()).toBe(false);

    component.updateCustomScore('FOCO', '70');
    component.updateCustomScore('RIGOR', 90);
    component.updateCustomScore('RIGOR', null);
    expect(component.customScores()['RIGOR']).toBeNull();
    component.updateCustomScore('RIGOR', '90');
    component.updateCustomScore('FOCO', '');
    expect(component.customScores()['FOCO']).toBeNull();
    component.updateCustomScore('FOCO', 70);

    expect(component.customScoresComplete()).toBe(true);
    component.useConversationExample();
    component.challenge.set('Desafío pack');
    component.onSubmit();

    expect(save.mock.calls[0][0].input.referenceScores).toEqual({ FOCO: 70, RIGOR: 90 });
    fixture.destroy();
  });

  it('rechaza el envío si el pack tiene un puntaje fuera de rango', () => {
    const { fixture, component } = build();
    fixture.componentRef.setInput('dimensionKeys', ['FOCO']);
    fixture.detectChanges();
    const save = vi.fn();
    component.save.subscribe(save);
    component.useConversationExample();
    component.challenge.set('Desafío');
    component.updateCustomScore('FOCO', 150);

    component.onSubmit();
    expect(save).not.toHaveBeenCalled();
  });

  it('hidrata el formulario desde un caso existente incluyendo metadata y feedback', () => {
    const initialCase: GoldenSetCaseDetail = {
      id: 'case-9',
      order: 0,
      author: 'author-1',
      reviewState: 'DRAFT',
      source: 'MANUAL',
      transcript: [
        { role: 'STUDENT', content: 'Hola' },
        { role: 'TUTOR', content: 'Hola, contame' }
      ],
      challengeContext: { statement: 'Enunciado previo' },
      metadata: { origin: 'import' },
      referenceScores: { AUTONOMY: 60, CLARITY: 61, COMPLIANCE: 62, EFFICIENCY: 63, PROGRESSION: 64, FOCO: 70 },
      referenceFeedback: { FOCO: 'bueno' }
    };

    const { fixture, component } = build();
    fixture.componentRef.setInput('dimensionKeys', ['FOCO']);
    fixture.componentRef.setInput('initialCase', initialCase);
    fixture.detectChanges();
    component.ngOnInit();

    expect(component.challenge()).toBe('Enunciado previo');
    expect(component.conversation()).toContain('ESTUDIANTE: Hola');
    expect(component.autonomy()).toBe(60);
    expect(component.progression()).toBe(64);
    expect(component.customScores()).toEqual({ FOCO: 70 });

    const save = vi.fn();
    component.save.subscribe(save);
    component.onSubmit();
    expect(save.mock.calls[0][0]).toMatchObject({
      caseId: 'case-9',
      input: { metadata: { origin: 'import' }, referenceFeedback: { FOCO: 'bueno' } }
    });
  });

  it('emite cancelación al pulsar cerrar y el botón Guardar respeta el estado', () => {
    const { fixture, component, element } = build();
    const cancel = vi.fn();
    const save = vi.fn();
    component.cancelRequested.subscribe(cancel);
    component.save.subscribe(save);

    (element.querySelector('.dialog-actions generic-button') as HTMLElement).click();
    expect(cancel).toHaveBeenCalled();

    const buttons = Array.from(element.querySelectorAll('.dialog-actions generic-button')) as HTMLElement[];
    buttons[1]?.click();
    expect(save).not.toHaveBeenCalled();

    fixture.destroy();
  });
});

describe('CaseFormDialogComponent · eventos de plantilla', () => {
  afterEach(() => {
    TestBed.resetTestingModule();
    vi.unstubAllGlobals();
  });

  it('ejecuta las acciones de las guías y el cierre del drawer', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    vi.stubGlobal('navigator', { clipboard: { writeText } });
    const { fixture, component, element } = build();
    const cancel = vi.fn();
    component.cancelRequested.subscribe(cancel);

    const guideButtons = fixture.debugElement.queryAll(By.css('.guide-actions generic-button'));
    (guideButtons[1]?.nativeElement as HTMLElement).click();
    expect(component.conversation()).toBe(component.conversationExample);

    (guideButtons[0]?.nativeElement as HTMLElement).click();
    await Promise.resolve();
    expect(writeText).toHaveBeenCalled();

    fixture.debugElement.query(By.css('generic-drawer')).triggerEventHandler('closed', undefined);
    expect(cancel).toHaveBeenCalled();
    expect(element).toBeTruthy();
  });

  it('propaga cambios de los textareas y de los puntajes estándar', () => {
    const { fixture, component } = build();

    const textareas = fixture.debugElement.queryAll(By.css('generic-textarea'));
    textareas[0]?.triggerEventHandler('valueChange', 'Desafío desde textarea');
    expect(component.challenge()).toBe('Desafío desde textarea');
    textareas[1]?.triggerEventHandler('valueChange', 'ESTUDIANTE: uno\nTUTOR: dos');
    expect(component.transcript()).toHaveLength(2);

    const inputs = fixture.debugElement.queryAll(By.css('.scores-section generic-input'));
    inputs.forEach((input) => input.triggerEventHandler('valueChange', ''));
    expect(component.standardScoresComplete()).toBe(false);

    const values = [88, 89, 90, 91, 92];
    inputs.forEach((input, index) => input.triggerEventHandler('valueChange', values[index]));
    expect(component.autonomy()).toBe(88);
    expect(component.clarity()).toBe(89);
    expect(component.compliance()).toBe(90);
    expect(component.efficiency()).toBe(91);
    expect(component.progression()).toBe(92);
    expect(component.standardScoresComplete()).toBe(true);

    inputs[0]?.triggerEventHandler('valueChange', '');
    expect(component.autonomy()).toBeNull();
  });

  it('propaga cambios de los puntajes de dimensión del pack', () => {
    const { fixture, component } = build();
    fixture.componentRef.setInput('dimensionKeys', ['FOCO', 'RIGOR']);
    fixture.detectChanges();

    const inputs = fixture.debugElement.queryAll(By.css('.custom-dimension-scores generic-input'));
    expect(inputs).toHaveLength(2);
    inputs[0]?.triggerEventHandler('valueChange', '77');
    inputs[1]?.triggerEventHandler('valueChange', 66);
    expect(component.customScores()).toEqual({ FOCO: 77, RIGOR: 66 });
  });
});
