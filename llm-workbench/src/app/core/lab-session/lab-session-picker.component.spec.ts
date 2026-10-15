import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { LAB_PERSONAS } from './lab-session.model';
import { LabSessionService } from './lab-session.service';
import { LabSessionPickerComponent } from './lab-session-picker.component';

function setup(overrides: Partial<{
  persona: ReturnType<typeof signal>;
  personaId: string | null;
  loading: boolean;
  error: string | null;
}> = {}) {
  const session = {
    persona: signal(overrides.persona?.() ?? null),
    personaId: () => overrides.personaId ?? null,
    isLoading: () => overrides.loading ?? false,
    errorMessage: () => overrides.error ?? null,
    login: vi.fn(),
    logout: vi.fn()
  };
  TestBed.configureTestingModule({
    imports: [LabSessionPickerComponent],
    providers: [{ provide: LabSessionService, useValue: session }]
  });
  const fixture = TestBed.createComponent(LabSessionPickerComponent);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, session };
}

describe('LabSessionPickerComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('expone las personas de laboratorio como opciones del selector', () => {
    const { component } = setup();
    expect(component.personaOptions).toHaveLength(LAB_PERSONAS.length);
    expect(component.personaOptions[0]).toMatchObject({ label: 'Admin de plataforma' });
  });

  it('muestra el rol de la persona activa sin estados de carga ni error', () => {
    const { element } = setup({
      persona: signal({ id: 'profesor', label: 'Profesor', roles: ['PROFESSOR', 'TUTOR'] }) as never
    });
    expect(element.querySelector('[data-testid="lab-session-role"]')?.textContent).toContain('PROFESSOR, TUTOR');
    expect(element.querySelector('.wb-lab-session__status')).toBeNull();
    expect(element.querySelector('.wb-lab-session__error')).toBeNull();
  });

  it('muestra el estado de carga', () => {
    const { element } = setup({ loading: true });
    expect(element.querySelector('.wb-lab-session__status')?.textContent).toContain('Cambiando sesión');
  });

  it('muestra el mensaje de error cuando existe', () => {
    const { element } = setup({ error: 'La sesión no es válida' });
    expect(element.querySelector('.wb-lab-session__error')?.textContent).toContain('La sesión no es válida');
  });

  it('inicia sesión con una persona válida y cierra sesión con el valor vacío', () => {
    const { fixture, session } = setup();

    fixture.debugElement.query(By.css('generic-select')).triggerEventHandler('valueChange', 'profesor');
    expect(session.login).toHaveBeenCalledWith('profesor');

    fixture.debugElement.query(By.css('generic-select')).triggerEventHandler('valueChange', '');
    expect(session.logout).toHaveBeenCalled();
  });
});
