import { HttpErrorResponse } from '@angular/common/http';

import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { GenericDrawer } from '@2026-p4-fe/ui';
import { describe, expect, it, vi } from 'vitest';

import { ShadowModelsStore } from '../data-access/shadow-models.store';
import {
  OPENAI_COMPATIBLE_BASE_URL_PRESETS,
  deterministicSupport,
  RegisterCredentialDialogComponent
} from './register-credential-dialog.component';

function setup(testModel: ReturnType<typeof vi.fn>) {
  TestBed.configureTestingModule({
    providers: [
      {
        provide: ShadowModelsStore,
        useValue: { providers: () => [], models: () => [], loadProviders: vi.fn(), testModel }
      }
    ]
  });
  const component = TestBed.createComponent(RegisterCredentialDialogComponent).componentInstance;
  component.createdCredentialId.set('cred-1');
  component.setModelId('gpt-4o');
  return component;
}

describe('RegisterCredentialDialogComponent · probar conexión', () => {
  it('muestra la respuesta del modelo cuando la conexión funciona', async () => {
    const testModel = vi.fn().mockResolvedValue({ text: ' conexión operativa ', inputTokens: 1, outputTokens: 1 });
    const component = setup(testModel);

    await component.testConnection();

    expect(testModel).toHaveBeenCalledWith('cred-1', 'gpt-4o');
    expect(component.testResult()).toEqual({
      ok: true,
      message: 'Conexión operativa. Respuesta del modelo: «conexión operativa»'
    });
    expect(component.testing()).toBe(false);
  });

  it('muestra el detalle del backend cuando falla', async () => {
    const component = setup(vi.fn().mockRejectedValue(
      new HttpErrorResponse({ status: 429, error: { detail: 'cuota agotada' } })
    ));

    await component.testConnection();

    expect(component.testResult()).toEqual({ ok: false, message: 'cuota agotada' });
    expect(component.testing()).toBe(false);
  });

  it('no prueba sin credencial creada ni sin modelo', async () => {
    const testModel = vi.fn();
    const component = setup(testModel);
    component.setModelId('  ');

    await component.testConnection();

    expect(testModel).not.toHaveBeenCalled();
  });

  it('descarta el resultado anterior al cambiar el modelo', async () => {
    const component = setup(vi.fn().mockResolvedValue({ text: 'ok', inputTokens: 0, outputTokens: 0 }));
    await component.testConnection();

    component.setModelId('gpt-4o-mini');

    expect(component.testResult()).toBeNull();
  });
});

describe('RegisterCredentialDialogComponent · URLs base sugeridas', () => {
  it('ofrece seis URL base HTTPS', () => {
    expect(OPENAI_COMPATIBLE_BASE_URL_PRESETS).toHaveLength(6);
    expect(OPENAI_COMPATIBLE_BASE_URL_PRESETS.every((p) => p.url.startsWith('https://'))).toBe(true);
  });

  it('solo aplica a baseUrl de openai-compatible', () => {
    const component = setup(vi.fn());

    component.onProviderChange('openai-compatible');
    expect(component.hasPresets('baseUrl')).toBe(true);
    expect(component.hasPresets('apiKey')).toBe(false);

    component.onProviderChange('gemini');
    expect(component.hasPresets('baseUrl')).toBe(false);
  });
});

describe('RegisterCredentialDialogComponent · registro condicionado a la prueba', () => {
  it('no deja registrar un modelo sin prueba exitosa', async () => {
    const createDeployment = vi.fn();
    TestBed.configureTestingModule({
      providers: [
        {
          provide: ShadowModelsStore,
          useValue: {
            providers: () => [],
            models: () => [],
            loadProviders: vi.fn(),
            testModel: vi.fn().mockRejectedValue(
              new HttpErrorResponse({ status: 429, error: { detail: 'cuota agotada' } })
            ),
            createDeployment
          }
        }
      ]
    });
    const component = TestBed.createComponent(RegisterCredentialDialogComponent).componentInstance;
    component.createdCredentialId.set('cred-1');
    component.setModelId('gpt-5-mini');

    expect(component.canRegisterModel()).toBe(false);
    await component.submitModel();
    expect(createDeployment).not.toHaveBeenCalled();

    await component.testConnection();
    expect(component.canRegisterModel()).toBe(false);
  });

  it('habilita el registro tras una prueba exitosa y lo deshabilita al cambiar de modelo', async () => {
    const component = setup(vi.fn().mockResolvedValue({ text: 'ok', inputTokens: 1, outputTokens: 1 }));

    await component.testConnection();
    expect(component.canRegisterModel()).toBe(true);

    component.setModelId('gpt-4o-mini');
    expect(component.canRegisterModel()).toBe(false);
  });
});

describe('RegisterCredentialDialogComponent · modelos deterministas', () => {
  const caps = (temperature: boolean, seed: boolean) => ({
    modelDiscovery: true,
    streaming: true,
    structuredJson: true,
    seed,
    temperature,
    topP: temperature,
    topK: false,
    providerFingerprint: true
  });
  const reasoning = { modelId: 'gpt-5-mini', capabilities: caps(false, false) };
  const regular = { modelId: 'gpt-4o', capabilities: caps(true, true) };

  it('distingue determinista, no determinista y desconocido', () => {
    expect(deterministicSupport(regular)).toBe(true);
    expect(deterministicSupport(reasoning)).toBe(false);
    expect(deterministicSupport({ modelId: 'x' })).toBeNull();
    expect(deterministicSupport({ modelId: 'y', capabilities: caps(true, false) })).toBe(false);
  });

  it('ordena primero los deterministas y rotula los que no lo son', () => {
    const component = setup(vi.fn());
    component.discoveredModels.set([reasoning, regular, { modelId: 'otro' }]);

    expect(component.sortedModels().map((m) => m.modelId)).toEqual(['gpt-4o', 'gpt-5-mini', 'otro']);
    expect(component.modelLabel(reasoning)).toBe('gpt-5-mini — sin parámetros deterministas');
    expect(component.modelLabel(regular)).toBe('gpt-4o');
    expect(component.modelLabel({ modelId: 'otro', displayName: 'Otro' })).toBe('Otro');
  });

  it('advierte solo cuando el modelo elegido no es determinista', () => {
    const component = setup(vi.fn());
    component.discoveredModels.set([reasoning, regular]);

    component.setModelId('gpt-4o');
    expect(component.modelWarning()).toBeNull();

    component.setModelId('gpt-5-mini');
    expect(component.modelWarning()).toContain('puntajes distintos');

    component.setModelId('escrito-a-mano');
    expect(component.modelWarning()).toBeNull();
  });
});

describe('RegisterCredentialDialogComponent · tarjetas de candidato', () => {
  const deployment = (modelId: string, slot: number | null) => ({
    id: modelId,
    providerKey: 'openai-compatible',
    modelId,
    state: 'ENABLED',
    evaluatorState: 'CANDIDATE' as const,
    calibrationTarget: false,
    createdAt: '2026-10-11T00:00:00Z',
    candidateSlot: slot
  });

  function build(models: ReturnType<typeof deployment>[], createDeployment = vi.fn()) {
    TestBed.configureTestingModule({
      providers: [
        {
          provide: ShadowModelsStore,
          useValue: {
            providers: () => [],
            models: () => models,
            loadProviders: vi.fn(),
            testModel: vi.fn().mockResolvedValue({ text: 'ok', inputTokens: 1, outputTokens: 1 }),
            createDeployment
          }
        }
      ]
    });
    const component = TestBed.createComponent(RegisterCredentialDialogComponent).componentInstance;
    component.createdCredentialId.set('cred-1');
    component.setModelId('gpt-4o');
    return component;
  }

  it('describe cada tarjeta como libre u ocupada por el modelo que reemplazaría', () => {
    const component = build([deployment('gpt-4o-mini', 1), deployment('fake', null)]);

    expect(component.slotOptions().map((option) => option.label)).toEqual([
      'Tarjeta 1 · ocupada por gpt-4o-mini (se reemplazará)',
      'Tarjeta 2 · libre',
      'Tarjeta 3 · libre'
    ]);
  });

  it('advierte que se archivará el modelo de la tarjeta elegida y no avisa si está libre', () => {
    const component = build([deployment('gpt-4o-mini', 1)]);

    component.slot.set(1);
    expect(component.replacedModel()).toBe('gpt-4o-mini');
    component.slot.set(2);
    expect(component.replacedModel()).toBeNull();
  });

  it('registra el modelo en la tarjeta elegida', async () => {
    const createDeployment = vi.fn().mockResolvedValue(deployment('gpt-4o', 2));
    const component = build([deployment('gpt-4o-mini', 1)], createDeployment);
    component.slot.set(2);
    await component.testConnection();

    await component.submitModel();

    expect(createDeployment).toHaveBeenCalledWith('cred-1', 'gpt-4o', 2);
  });

  it('vuelve a la tarjeta 1 al reiniciar el diálogo', async () => {
    const component = build([], vi.fn().mockResolvedValue(deployment('gpt-4o', 3)));
    component.slot.set(3);
    await component.testConnection();

    await component.submitModel();

    expect(component.slot()).toBe(1);
  });
});

describe('RegisterCredentialDialogComponent · envío del formulario', () => {
  it('el submit del formulario no navega (sin FormsModule el envío nativo recargaba la página)', async () => {
    TestBed.configureTestingModule({
      providers: [
        {
          provide: ShadowModelsStore,
          useValue: { providers: () => [], models: () => [], loadProviders: vi.fn() }
        }
      ]
    });
    const fixture = TestBed.createComponent(RegisterCredentialDialogComponent);
    fixture.detectChanges();
    const form: HTMLFormElement = fixture.nativeElement.querySelector('form');
    const submit = new Event('submit', { cancelable: true, bubbles: true });

    form.dispatchEvent(submit);

    expect(submit.defaultPrevented).toBe(true);
  });
});

describe('RegisterCredentialDialogComponent · render de la plantilla', () => {
  const caps = (deterministic: boolean) => ({
    modelDiscovery: true,
    streaming: true,
    structuredJson: true,
    seed: deterministic,
    temperature: deterministic,
    topP: deterministic,
    topK: false,
    providerFingerprint: true
  });

  const openaiProvider = {
    key: 'openai-compatible',
    displayName: 'OpenAI Compatible',
    adapterVersion: '1.0.0',
    credentialFields: [
      { key: 'baseUrl', label: 'Base URL', required: true, secret: false },
      { key: 'apiKey', label: 'API Key', required: true, secret: true }
    ],
    capabilities: caps(true)
  };
  const fakeProvider = {
    key: 'fake',
    displayName: 'Fake',
    adapterVersion: '1.0.0',
    credentialFields: [],
    capabilities: { ...caps(false), modelDiscovery: false }
  };
  const noDiscoveryProvider = {
    key: 'onnx-local',
    displayName: 'ONNX Local',
    adapterVersion: '1.0.0',
    credentialFields: [{ key: 'apiKey', label: 'API Key', required: true, secret: true }],
    capabilities: { ...caps(false), modelDiscovery: false }
  };

  function deployment(modelId: string, slot: number | null) {
    return {
      id: modelId,
      providerKey: 'openai-compatible',
      modelId,
      state: 'ENABLED',
      evaluatorState: 'CANDIDATE' as const,
      calibrationTarget: false,
      createdAt: '2026-10-11T00:00:00Z',
      candidateSlot: slot
    };
  }

  function render(storeOverrides: Record<string, unknown> = {}) {
    const store = {
      providers: () => [openaiProvider, fakeProvider, noDiscoveryProvider],
      models: () => [] as readonly ReturnType<typeof deployment>[],
      loadProviders: vi.fn(),
      testModel: vi.fn().mockResolvedValue({ text: 'ok', inputTokens: 1, outputTokens: 1 }),
      createCredential: vi.fn(),
      discoverModelsFor: vi.fn().mockResolvedValue([]),
      createDeployment: vi.fn(),
      ...storeOverrides
    };
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({ providers: [{ provide: ShadowModelsStore, useValue: store }] });
    const fixture = TestBed.createComponent(RegisterCredentialDialogComponent);
    fixture.detectChanges();
    return { fixture, component: fixture.componentInstance, store };
  }

  it('renderiza el paso de credencial con campos secretos, no secretos y sus ayudas', () => {
    const { fixture, component } = render();
    component.onProviderChange('openai-compatible');
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Registrar Proveedor / Modelo');
    expect(text).toContain('Base URL');
    expect(text).toContain('API Key');
    expect(text).toContain('Viaja cifrado');
    expect(text).toContain('Elegí una de la lista');
    expect(fixture.nativeElement.querySelectorAll('generic-input').length).toBe(3);
  });

  it('avisa cuando el proveedor no requiere credenciales y al cargar el catálogo', () => {
    const { fixture, component } = render();
    component.onProviderChange('fake');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('no requiere credenciales');

    const empty = render({ providers: () => [] });
    expect(empty.fixture.nativeElement.textContent).toContain('Cargando catálogo de proveedores');
  });

  it('envía el formulario de credencial, avanza al paso de modelo y dispara el discovery', async () => {
    const { fixture, component, store } = render({
      createCredential: vi.fn().mockResolvedValue({ id: 'cred-1', providerKey: 'openai-compatible', displayName: 'OpenAI', mask: '***', state: 'ACTIVE', createdAt: '2026-01-01' }),
      discoverModelsFor: vi.fn().mockResolvedValue([{ modelId: 'gpt-4o', capabilities: caps(true) }])
    });

    const select = fixture.nativeElement.querySelector('generic-select select') as HTMLSelectElement;
    select.value = 'openai-compatible';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();

    const inputs = fixture.nativeElement.querySelectorAll('generic-input input') as NodeListOf<HTMLInputElement>;
    expect(inputs.length).toBe(3);
    inputs[0].value = 'OpenAI'; // Nombre visible
    inputs[0].dispatchEvent(new Event('input'));
    inputs[1].value = 'https://api.openai.com/v1'; // baseUrl
    inputs[1].dispatchEvent(new Event('input'));
    inputs[2].value = 'sk-secret'; // apiKey
    inputs[2].dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const form = fixture.nativeElement.querySelector('form') as HTMLFormElement;
    form.dispatchEvent(new Event('submit', { cancelable: true, bubbles: true }));

    await vi.waitFor(() => expect(component.step()).toBe('model'));
    expect(store.createCredential).toHaveBeenCalled();
    expect(store.discoverModelsFor).toHaveBeenCalledWith('cred-1');
    expect(component.modelId()).toBe('gpt-4o');
  });

  it('renderiza el paso de modelo con descubrimiento, advertencia y tarjeta ocupada', () => {
    const { fixture, component } = render({
      models: () => [deployment('gpt-4o-mini', 1)],
      discoverModelsFor: vi.fn().mockResolvedValue([])
    });
    component.step.set('model');
    component.createdCredentialId.set('cred-1');
    component.onProviderChange('openai-compatible');
    component.discoveredModels.set([
      { modelId: 'gpt-4o', capabilities: caps(true) },
      { modelId: 'o3-mini', capabilities: caps(false) }
    ]);
    component.discoveryAttempted.set(true);
    component.setModelId('o3-mini');
    component.slot.set(1);
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Credencial registrada:');
    expect(text).toContain('cred-1');
    expect(text).toContain('puntajes distintos');
    expect(text).toContain('archiva gpt-4o-mini');
    expect(text).toContain('Registrar Modelo');
  });

  it('renderiza el ingreso manual del modelo cuando el proveedor no soporta discovery', () => {
    const { fixture, component } = render();
    component.step.set('model');
    component.createdCredentialId.set('cred-2');
    component.onProviderChange('onnx-local');
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Modelo ID');
    expect(fixture.nativeElement.textContent).toContain('Probá la conexión');

    component.testResult.set({ ok: false, message: 'sin conexión' });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('sin conexión');
  });

  it('prueba la conexión desde el botón de la plantilla', async () => {
    const testModel = vi.fn().mockResolvedValue({ text: ' pong ', inputTokens: 1, outputTokens: 1 });
    const { fixture, component } = render({ testModel });
    component.step.set('model');
    component.createdCredentialId.set('cred-3');
    component.onProviderChange('onnx-local');
    component.setModelId('llama');
    fixture.detectChanges();

    const buttons = Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[];
    const testButton = buttons.find((button) => (button.textContent ?? '').includes('Probar conexión'));
    (testButton!.querySelector('button') ?? testButton!).click();

    await vi.waitFor(() => expect(testModel).toHaveBeenCalledWith('cred-3', 'llama'));
    await vi.waitFor(() => expect(component.testResult()?.ok).toBe(true));
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Conexión operativa');
  });

  it('emite el cierre con la credencial creada o sin ella', () => {
    const { fixture, component } = render();
    const closed = vi.fn();
    component.closed.subscribe(closed);

    component.cancel();
    expect(closed).toHaveBeenCalledWith(undefined);

    component.onProviderChange('openai-compatible');
    component.displayName.set('Mi proveedor');
    component.createdCredentialId.set('cred-9');
    component.cancel();
    expect(closed).toHaveBeenLastCalledWith({
      credentialCreated: true,
      credentialId: 'cred-9',
      providerKey: 'openai-compatible',
      displayName: 'Mi proveedor'
    });
    fixture.detectChanges();
  });

  it('edita modelo y tarjeta desde los selects y cancela desde los botones de la UI', () => {
    const { fixture, component } = render({ models: () => [deployment('gpt-4o-mini', 1)] });
    component.step.set('model');
    component.createdCredentialId.set('cred-1');
    component.onProviderChange('openai-compatible');
    component.discoveredModels.set([
      { modelId: 'gpt-4o', capabilities: caps(true) },
      { modelId: 'o3-mini', capabilities: caps(false) }
    ]);
    component.discoveryAttempted.set(true);
    fixture.detectChanges();

    const selects = fixture.nativeElement.querySelectorAll('generic-select select') as NodeListOf<HTMLSelectElement>;
    selects[0].value = 'o3-mini';
    selects[0].dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(component.modelId()).toBe('o3-mini');

    selects[1].value = '2';
    selects[1].dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(component.slot()).toBe(2);

    const cancel = (Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[]).find((b) => (b.textContent ?? '').trim() === 'Cancelar') as HTMLElement;
    (cancel.querySelector('button') ?? cancel).click();
    expect(component.step()).toBe('model');
  });

  it('arma dinámicamente el formulario secreto y alterna su visibilidad', () => {
    const { fixture, component } = render({ models: () => [deployment('gpt-4o-mini', 1)] });
    component.step.set('model');
    component.createdCredentialId.set('cred-1');
    component.onProviderChange('onnx-local');
    fixture.detectChanges();

    const modelInput = fixture.nativeElement.querySelector('generic-input input') as HTMLInputElement;
    modelInput.value = 'llama-manual';
    modelInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(component.modelId()).toBe('llama-manual');

    // El kit resuelve la visibilidad internamente; los helpers siguen siendo parte del contrato.
    expect(component.isSecretVisible('apiKey')).toBe(false);
    component.toggleSecretVisible('apiKey');
    expect(component.isSecretVisible('apiKey')).toBe(true);
    component.toggleSecretVisible('apiKey');
    expect(component.isSecretVisible('apiKey')).toBe(false);
  });

  it('envía el formulario del modelo y emite el cierre del drawer', async () => {
    const deploymentMock = vi.fn().mockResolvedValue(deployment('gpt-4o', 1));
    const { fixture, component } = render({ createDeployment: deploymentMock, models: () => [deployment('gpt-4o-mini', 1)] });
    const registered = vi.fn();
    component.registered.subscribe(registered);

    component.step.set('model');
    component.createdCredentialId.set('cred-1');
    component.onProviderChange('openai-compatible');
    component.setModelId('gpt-4o');
    component.testResult.set({ ok: true, message: 'ok' });
    fixture.detectChanges();

    const form = fixture.nativeElement.querySelector('form') as HTMLFormElement;
    form.dispatchEvent(new Event('submit', { cancelable: true, bubbles: true }));

    await vi.waitFor(() => expect(deploymentMock).toHaveBeenCalledWith('cred-1', 'gpt-4o', 1));
    await vi.waitFor(() => expect(registered).toHaveBeenCalled());
    expect(component.step()).toBe('credential');
  });

  it('cierra el diálogo desde la salida del drawer', () => {
    const { fixture, component } = render();
    const closed = vi.fn();
    component.closed.subscribe(closed);

    const drawer = fixture.debugElement.query(By.directive(GenericDrawer)).componentInstance as GenericDrawer;
    drawer.closed.emit();

    expect(closed).toHaveBeenCalledWith(undefined);
  });

  it('resuelve campos y capacidades cuando no hay proveedor seleccionado', () => {
    const { component } = render();
    expect(component.credentialFields()).toEqual([]);
    expect(component.supportsDiscovery()).toBe(false);
  });

  it('muestra el mensaje genérico ante un error que no es HttpErrorResponse', async () => {
    const { component } = render({
      createCredential: vi.fn().mockRejectedValue(new Error('boom'))
    });
    component.onProviderChange('fake');
    component.providerKey.set('fake');
    component.displayName.set('X');

    await component.submitCredential();

    expect(component.errorMessage()).toBe('No se pudo completar la operación');
  });

  it('usa la tarjeta 1 cuando no hay ninguna libre', async () => {
    const { component } = render({
      models: () => [deployment('a', 1), deployment('b', 2), deployment('c', 3)],
      createCredential: vi.fn().mockResolvedValue({ id: 'cred-1', providerKey: 'fake', displayName: 'X', mask: '', state: 'ACTIVE', createdAt: '2026-01-01' })
    });
    component.onProviderChange('fake');
    component.providerKey.set('fake');
    component.displayName.set('X');

    await component.submitCredential();

    expect(component.slot()).toBe(1);
  });

  it('no cambia el modelo cuando el discovery no devuelve resultados', async () => {
    const { component } = render({
      createCredential: vi.fn().mockResolvedValue({ id: 'cred-1', providerKey: 'openai-compatible', displayName: 'X', mask: '', state: 'ACTIVE', createdAt: '2026-01-01' }),
      discoverModelsFor: vi.fn().mockResolvedValue([])
    });
    component.onProviderChange('openai-compatible');
    component.providerKey.set('openai-compatible');
    component.displayName.set('X');
    component.setFieldValue('baseUrl', 'https://api.openai.com/v1');
    component.setFieldValue('apiKey', 'sk-x');

    await component.submitCredential();

    expect(component.discoveryAttempted()).toBe(true);
    expect(component.modelId()).toBe('');
  });
});

