import { HttpErrorResponse } from '@angular/common/http';

import { TestBed } from '@angular/core/testing';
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
  it('ofrece cinco URL base HTTPS', () => {
    expect(OPENAI_COMPATIBLE_BASE_URL_PRESETS).toHaveLength(5);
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
