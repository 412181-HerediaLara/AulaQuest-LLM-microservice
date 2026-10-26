import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { AttemptCloseDraft } from '../../models/evaluador.models';
import { TRANSCRIPT_PRESETS } from '../../scenarios/attempt-closed';
import { AttemptCloseFormComponent } from './attempt-close-form.component';

describe('AttemptCloseFormComponent', () => {
  const render = (inputs: Record<string, unknown> = {}) => {
    const fixture = TestBed.createComponent(AttemptCloseFormComponent);
    fixture.componentRef.setInput('attemptId', 'a-1');
    fixture.componentRef.setInput('defaultCohort', 'c-1');
    fixture.componentRef.setInput('defaultLearner', 'l-1');
    fixture.componentRef.setInput('presets', TRANSCRIPT_PRESETS);
    for (const [name, value] of Object.entries(inputs)) {
      fixture.componentRef.setInput(name, value);
    }
    fixture.detectChanges();
    const published: AttemptCloseDraft[] = [];
    fixture.componentInstance.publish.subscribe(draft => published.push(draft));
    return { component: fixture.componentInstance, published, el: fixture.nativeElement as HTMLElement };
  };

  it('emite el cierre con la transcripción por defecto', () => {
    const { component, published } = render();

    component.submit();

    expect(published).toEqual([
      { attemptId: 'a-1', courseCohortId: 'c-1', learnerId: 'l-1', transcript: TRANSCRIPT_PRESETS[0].transcript },
    ]);
  });

  it('400 local: una transcripción que no es JSON no se publica y se explica', () => {
    const { component, published, el } = render();
    component.transcriptText.set('{ no es json');

    component.submit();

    expect(published).toEqual([]);
    expect(component.message()).toContain('no es JSON válido');
    expect(el.querySelector('#f-status')?.getAttribute('aria-live')).toBe('polite');
  });

  it('un ejemplo reemplaza la transcripción', () => {
    const { component, published } = render();

    component.usePreset(TRANSCRIPT_PRESETS[2].transcript);
    component.submit();

    expect(published[0].transcript).toEqual([]);
  });

  it('mientras publica no emite otra vez: no duplica la publicación', () => {
    const { component, published } = render({ submitting: true });

    component.submit();

    expect(published).toEqual([]);
  });

  it('reenviar solo si ya se publicó y no hay nada en curso', () => {
    const { component } = render({ canResend: false });
    let resends = 0;
    component.resend.subscribe(() => resends++);

    component.requestResend();

    expect(resends).toBe(0);
  });

  it('todos los campos tienen etiqueta', () => {
    const { el } = render();

    for (const id of ['f-attempt', 'f-cohort', 'f-learner', 'f-transcript']) {
      expect(el.querySelector(`label[for="${id}"]`)).not.toBeNull();
    }
  });
});
