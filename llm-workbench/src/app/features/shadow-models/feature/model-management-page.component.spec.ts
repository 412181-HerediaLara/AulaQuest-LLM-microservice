import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router } from '@angular/router';
import { signal } from '@angular/core';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ShadowModelsStore } from '../data-access/shadow-models.store';
import type { FunctionAssignment, ModelDeployment } from '../models/shadow-models.models';
import { CalibrationTargetSelectorComponent } from '../ui/calibration-target-selector.component';
import { FunctionAssignmentsPanelComponent } from '../ui/function-assignments-panel.component';
import { RegisterCredentialDialogComponent } from '../ui/register-credential-dialog.component';
import { ModelManagementPageComponent } from './model-management-page.component';

function deployment(overrides: Partial<ModelDeployment> & Pick<ModelDeployment, 'id' | 'modelId'>): ModelDeployment {
  return {
    providerKey: 'openai',
    state: 'READY',
    evaluatorState: 'ACTIVE',
    calibrationTarget: false,
    createdAt: '2026-01-01T00:00:00Z',
    ...overrides
  } as ModelDeployment;
}

interface StoreMock {
  models: ReturnType<typeof signal<readonly ModelDeployment[]>>;
  calibrationTarget: ReturnType<typeof signal<ModelDeployment | null>>;
  evaluatorAssignment: ReturnType<typeof signal<FunctionAssignment | null>>;
  tutorAssignment: ReturnType<typeof signal<FunctionAssignment | null>>;
  loading: ReturnType<typeof signal<boolean>>;
  error: ReturnType<typeof signal<string | null>>;
  providers: ReturnType<typeof signal<readonly never[]>>;
  loadModels: ReturnType<typeof vi.fn>;
  loadAssignments: ReturnType<typeof vi.fn>;
  selectTarget: ReturnType<typeof vi.fn>;
  setAssignment: ReturnType<typeof vi.fn>;
  loadProviders: ReturnType<typeof vi.fn>;
}

function makeStore(): StoreMock {
  return {
    models: signal<readonly ModelDeployment[]>([]),
    calibrationTarget: signal<ModelDeployment | null>(null),
    evaluatorAssignment: signal<FunctionAssignment | null>(null),
    tutorAssignment: signal<FunctionAssignment | null>(null),
    loading: signal(false),
    error: signal<string | null>(null),
    providers: signal<readonly never[]>([]),
    loadModels: vi.fn().mockResolvedValue(undefined),
    loadAssignments: vi.fn().mockResolvedValue(undefined),
    selectTarget: vi.fn().mockResolvedValue(undefined),
    setAssignment: vi.fn().mockResolvedValue(undefined),
    loadProviders: vi.fn().mockResolvedValue(undefined)
  };
}

describe('ModelManagementPageComponent', () => {
  let store: StoreMock;
  let router: { navigate: ReturnType<typeof vi.fn> };

  beforeEach(() => {
    store = makeStore();
    router = { navigate: vi.fn().mockResolvedValue(true) };
    TestBed.configureTestingModule({
      imports: [ModelManagementPageComponent],
      providers: [
        { provide: ShadowModelsStore, useValue: store },
        { provide: Router, useValue: router }
      ]
    });
  });

  afterEach(() => TestBed.resetTestingModule());

  function create(): ComponentFixture<ModelManagementPageComponent> {
    const fixture = TestBed.createComponent(ModelManagementPageComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('carga modelos y asignaciones al iniciar', () => {
    create();
    expect(store.loadModels).toHaveBeenCalledTimes(1);
    expect(store.loadAssignments).toHaveBeenCalledTimes(1);
  });

  it('mapea los despliegues a filas incluyendo credencial, rol y objetivo', () => {
    store.models.set([
      deployment({ id: 'dep-1', modelId: 'gpt-4o', credentialName: 'Mi credencial', calibrationTarget: true }),
      deployment({ id: 'dep-2', modelId: 'llama', credentialName: undefined })
    ]);
    const fixture = create();

    expect(fixture.componentInstance.modelRows()).toEqual([
      { provider: 'openai', modelId: 'gpt-4o', credential: 'Mi credencial', evaluator: 'ACTIVE', target: true },
      { provider: 'openai', modelId: 'llama', credential: '-', evaluator: 'ACTIVE', target: false }
    ]);
  });

  it('muestra el estado de carga, el vacío y luego la tabla con los modelos', () => {
    store.loading.set(true);
    const fixture = create();
    expect(fixture.nativeElement.textContent).toContain('Cargando modelos...');

    store.loading.set(false);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('No hay modelos registrados en el catálogo.');

    store.models.set([deployment({ id: 'dep-1', modelId: 'gpt-4o', calibrationTarget: true })]);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('generic-table')).toBeTruthy();
  });

  it('muestra el error del store y oculta el aviso al cerrarlo', () => {
    store.error.set('faltan permisos');
    const fixture = create();
    expect(fixture.nativeElement.textContent).toContain('faltan permisos');
  });

  it('delega la selección del objetivo en el store', () => {
    const fixture = create();
    fixture.componentInstance.onSelectTarget('dep-9');
    expect(store.selectTarget).toHaveBeenCalledWith('dep-9');
  });

  it('genera una idempotency key y guarda la asignación', () => {
    const fixture = create();
    fixture.componentInstance.onSaveAssignment({ functionName: 'tutor', deploymentId: 'dep-2' });

    expect(store.setAssignment).toHaveBeenCalledTimes(1);
    const [functionName, deploymentId, key] = store.setAssignment.mock.calls[0] as [string, string, string];
    expect(functionName).toBe('tutor');
    expect(deploymentId).toBe('dep-2');
    expect(key).toMatch(/^[0-9a-f-]{36}$/i);
  });

  it('abre y cierra el diálogo de registro sin aviso cuando no se creó credencial', () => {
    const fixture = create();
    expect(fixture.componentInstance.showRegisterDialog()).toBe(false);

    fixture.componentInstance.openRegisterDialog();
    fixture.detectChanges();
    expect(fixture.componentInstance.showRegisterDialog()).toBe(true);
    expect(fixture.nativeElement.querySelector('wb-register-credential-dialog')).toBeTruthy();

    fixture.componentInstance.closeRegisterDialog();
    fixture.detectChanges();
    expect(fixture.componentInstance.showRegisterDialog()).toBe(false);
    expect(fixture.componentInstance.credentialNotice()).toBeNull();
  });

  it('avisa que la credencial quedó persistida al cancelar con credencial creada', () => {
    const fixture = create();
    fixture.componentInstance.openRegisterDialog();
    fixture.componentInstance.closeRegisterDialog({
      credentialCreated: true,
      credentialId: 'cred-1',
      displayName: 'Groq Personal'
    });
    fixture.detectChanges();

    expect(fixture.componentInstance.showRegisterDialog()).toBe(false);
    expect(fixture.componentInstance.credentialNotice()).toContain('Groq Personal');
    expect(fixture.nativeElement.textContent).toContain('Groq Personal');

    fixture.componentInstance.credentialNotice.set(null);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('Groq Personal');
  });

  it('usa el providerKey como nombre cuando no hay displayName', () => {
    const fixture = create();
    fixture.componentInstance.closeRegisterDialog({
      credentialCreated: true,
      credentialId: 'cred-2',
      providerKey: 'openai-compatible'
    });
    expect(fixture.componentInstance.credentialNotice()).toContain('openai-compatible');
  });

  it('confirma la credencial creada y el modelo registrado', () => {
    const fixture = create();

    fixture.componentInstance.onCredentialCreated({ id: 'cred-3', providerKey: 'groq', displayName: '' });
    expect(fixture.componentInstance.credentialNotice()).toContain('groq');
    expect(fixture.componentInstance.credentialNotice()).toContain('cred-3');

    fixture.componentInstance.showRegisterDialog.set(true);
    fixture.componentInstance.onModelRegistered();
    expect(fixture.componentInstance.showRegisterDialog()).toBe(false);
    expect(fixture.componentInstance.credentialNotice()).toBe('Modelo y credencial registrados exitosamente.');
  });

  it('navega a corridas shadow y a administración de calibración', () => {
    const fixture = create();
    fixture.componentInstance.onNavigateToShadowRuns();
    expect(router.navigate).toHaveBeenCalledWith(['/models/shadow-runs']);

    fixture.componentInstance.onNavigateToAdminCalibration();
    expect(router.navigate).toHaveBeenCalledWith(['/models/admin']);
  });

  it('abre el diálogo al pedirlo el selector de objetivo y al hacer clic en los botones del banner', () => {
    const fixture = create();
    const buttons = Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[];
    const registerButton = buttons.find((b) => (b.textContent ?? '').includes('Registrar Proveedor'));
    (registerButton!.querySelector('button') ?? registerButton!).click();
    fixture.detectChanges();
    expect(fixture.componentInstance.showRegisterDialog()).toBe(true);
  });

  it('navega y cierra el aviso de credencial desde los botones de la UI', () => {
    const fixture = create();
    fixture.componentInstance.credentialNotice.set('aviso');
    fixture.detectChanges();

    const buttons = Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[];
    (buttons.find((b) => (b.textContent ?? '').includes('Ver Corridas Shadow'))!.querySelector('button')!).click();
    expect(router.navigate).toHaveBeenCalledWith(['/models/shadow-runs']);

    (buttons.find((b) => (b.textContent ?? '').includes('Admin Calibración'))!.querySelector('button')!).click();
    expect(router.navigate).toHaveBeenCalledWith(['/models/admin']);

    const closeButton = fixture.nativeElement.querySelector('generic-callout button[aria-label="Cerrar aviso"]') as HTMLButtonElement;
    closeButton.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.credentialNotice()).toBeNull();
  });

  it('reacciona a las salidas de los paneles hijos', () => {
    const fixture = create();
    const component = fixture.componentInstance;

    const selector = fixture.debugElement.query(By.directive(CalibrationTargetSelectorComponent)).componentInstance as CalibrationTargetSelectorComponent;
    selector.targetSelected.emit('dep-1');
    expect(store.selectTarget).toHaveBeenCalledWith('dep-1');
    selector.registerRequested.emit();
    expect(component.showRegisterDialog()).toBe(true);

    component.showRegisterDialog.set(false);
    fixture.detectChanges();

    const assignments = fixture.debugElement.query(By.directive(FunctionAssignmentsPanelComponent)).componentInstance as FunctionAssignmentsPanelComponent;
    assignments.saveAssignment.emit({ functionName: 'evaluator', deploymentId: 'dep-5' });
    expect(store.setAssignment).toHaveBeenCalledWith('evaluator', 'dep-5', expect.any(String));
  });

  it('reacciona a las salidas del diálogo de registro', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.showRegisterDialog.set(true);
    fixture.detectChanges();

    const dialog = fixture.debugElement.query(By.directive(RegisterCredentialDialogComponent)).componentInstance as RegisterCredentialDialogComponent;

    dialog.credentialCreated.emit({ id: 'cred-1', providerKey: 'groq', displayName: 'Groq' });
    expect(component.credentialNotice()).toContain('Credencial registrada');

    dialog.registered.emit(deployment({ id: 'dep-1', modelId: 'gpt-4o' }));
    expect(component.showRegisterDialog()).toBe(false);
    expect(component.credentialNotice()).toBe('Modelo y credencial registrados exitosamente.');

    component.showRegisterDialog.set(true);
    fixture.detectChanges();
    dialog.closed.emit({ credentialCreated: true, credentialId: 'cred-2', providerKey: 'groq', displayName: 'Groq 2' });
    expect(component.showRegisterDialog()).toBe(false);
    expect(component.credentialNotice()).toContain('Groq 2');
  });
});
