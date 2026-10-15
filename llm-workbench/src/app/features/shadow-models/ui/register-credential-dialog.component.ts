import { HttpErrorResponse } from '@angular/common/http';
import { CdkTrapFocus } from '@angular/cdk/a11y';
import { GenericButton, GenericCallout, GenericDrawer, GenericInput, GenericSelect } from '@2026-p4-fe/ui';
import type { GenericSelectOption } from '@2026-p4-fe/ui';

import { ChangeDetectionStrategy, Component, OnInit, computed, inject, output, signal } from '@angular/core';

import { buildProblemDetail, humanMessageFor } from '../../../core/http/problem-detail.model';
import { ShadowModelsStore } from '../data-access/shadow-models.store';
import type {
  BaseUrlPreset,
  DiscoveredModel,
  ModelDeployment,
  ProviderCredentialField
} from '../models/shadow-models.models';

function problemDetail(err: unknown): string {
  if (err instanceof HttpErrorResponse) {
    return humanMessageFor(buildProblemDetail({ status: err.status, body: err.error }));
  }
  return 'No se pudo completar la operación';
}

/** URL base de los proveedores compatibles con OpenAI más usados. */
export const OPENAI_COMPATIBLE_BASE_URL_PRESETS: readonly BaseUrlPreset[] = [
  { label: 'OpenAI', url: 'https://api.openai.com/v1' },
  { label: 'Google Gemini', url: 'https://generativelanguage.googleapis.com/v1beta/openai' },
  { label: 'Groq', url: 'https://api.groq.com/openai/v1' },
  { label: 'OpenRouter', url: 'https://openrouter.ai/api/v1' },
  { label: 'Together AI', url: 'https://api.together.xyz/v1' },
  { label: 'DeepSeek', url: 'https://api.deepseek.com/v1' }
];

/** Cantidad de tarjetas de candidato que admite el backend. */
const CANDIDATE_SLOTS: readonly number[] = [1, 2, 3];

/** Etiqueta que advierte que el modelo no admite los parámetros deterministas. */
const NON_DETERMINISTIC_LABEL = 'sin parámetros deterministas';

/**
 * La calibración fija `temperature` y `seed` para que el mismo caso dé el mismo
 * puntaje. Sin capacidades declaradas no se afirma nada del modelo.
 */
export function deterministicSupport(model: DiscoveredModel): boolean | null {
  const caps = model.capabilities;
  return caps === undefined ? null : caps.temperature && caps.seed;
}

/**
 * Diálogo de alta de proveedor/modelo en dos pasos reales contra el backend:
 *
 * 1. Credencial: el formulario se arma dinámicamente a partir de
 *    `ProviderDescriptor.credentialFields` (`GET /admin/providers`), no de una
 *    lista fija — un adaptador sin campos (`fake`, `onnx-local`) no pide nada.
 * 2. Modelo: tras crear la credencial, se intenta `discoverModels`; si el
 *    proveedor no soporta discovery o la lista vuelve vacía, se permite
 *    ingresar el `modelId` a mano (fallback, nunca bloqueante).
 */
@Component({
  selector: 'wb-register-credential-dialog',
  standalone: true,
  imports: [CdkTrapFocus, GenericButton, GenericCallout, GenericDrawer, GenericInput, GenericSelect],
  templateUrl: './register-credential-dialog.component.html',
  styleUrl: './register-credential-dialog.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class RegisterCredentialDialogComponent implements OnInit {
  private readonly store = inject(ShadowModelsStore);

  readonly providers = this.store.providers;

  readonly providerOptions = computed<GenericSelectOption[]>(() =>
    this.providers().map((provider) => ({ value: provider.key, label: provider.displayName }))
  );

  readonly step = signal<'credential' | 'model'>('credential');
  readonly providerKey = signal<string>('');
  readonly displayName = signal<string>('');
  /** Valores de `configuration`/`secrets` tecleados, por clave de campo. */
  readonly fieldValues = signal<Record<string, string>>({});
  readonly showSecret = signal<Record<string, boolean>>({});

  readonly submitting = signal<boolean>(false);
  readonly errorMessage = signal<string | null>(null);

  /** Credencial ya creada (paso 1 completo); null mientras se completa el paso 1. */
  readonly createdCredentialId = signal<string | null>(null);
  readonly discoveredModels = signal<readonly DiscoveredModel[]>([]);
  readonly discoveryAttempted = signal(false);
  readonly modelId = signal<string>('');

  readonly baseUrlPresets = OPENAI_COMPATIBLE_BASE_URL_PRESETS;

  /** Tarjeta de candidato donde se registra el modelo; ocuparla reemplaza al modelo que tenía. */
  readonly slot = signal<number>(1);
  readonly slotOptions = computed(() => {
    const occupants = new Map<number, string>();
    for (const model of this.store.models()) {
      if (model.candidateSlot !== null && model.candidateSlot !== undefined) {
        occupants.set(model.candidateSlot, model.modelId);
      }
    }
    return CANDIDATE_SLOTS.map((slot) => ({
      slot,
      occupant: occupants.get(slot) ?? null,
      label:
        occupants.has(slot)
          ? `Tarjeta ${slot} · ocupada por ${occupants.get(slot)} (se reemplazará)`
          : `Tarjeta ${slot} · libre`
    }));
  });

  readonly slotSelectOptions = computed<GenericSelectOption[]>(() =>
    this.slotOptions().map((option) => ({ value: String(option.slot), label: option.label }))
  );
  /** Modelo que se reemplazaría con la tarjeta elegida, si está ocupada. */
  readonly replacedModel = computed(
    () => this.slotOptions().find((option) => option.slot === this.slot())?.occupant ?? null
  );
  readonly testing = signal<boolean>(false);
  readonly testResult = signal<{ ok: boolean; message: string } | null>(null);

  /** Los modelos deterministas primero: el preseleccionado es el más apto para evaluar. */
  readonly sortedModels = computed(() =>
    [...this.discoveredModels()].sort(
      (a, b) =>
        Number(deterministicSupport(b) === true) - Number(deterministicSupport(a) === true)
    )
  );

  readonly discoveredModelOptions = computed<GenericSelectOption[]>(() =>
    this.sortedModels().map((model) => ({ value: model.modelId, label: this.modelLabel(model) }))
  );

  /** Aviso si el modelo elegido no admite determinismo; null si no aplica. */
  readonly modelWarning = computed<string | null>(() => {
    const chosen = this.discoveredModels().find((m) => m.modelId === this.modelId());
    return chosen !== undefined && deterministicSupport(chosen) === false
      ? 'Este modelo no admite temperatura ni semilla fijas: el mismo caso puede recibir puntajes distintos entre corridas, lo que complica las apelaciones. Revisá la estabilidad en la calibración.'
      : null;
  });

  readonly selectedProvider = computed(
    () => this.providers().find((p) => p.key === this.providerKey()) ?? null
  );

  readonly credentialFields = computed<readonly ProviderCredentialField[]>(
    () => this.selectedProvider()?.credentialFields ?? []
  );

  readonly supportsDiscovery = computed(
    () => this.selectedProvider()?.capabilities.modelDiscovery ?? false
  );

  readonly canSubmitCredential = computed(() => {
    if (this.providerKey().trim() === '' || this.displayName().trim() === '') {
      return false;
    }
    const values = this.fieldValues();
    return this.credentialFields().every(
      (field) => !field.required || (values[field.key] ?? '').trim() !== ''
    );
  });

  readonly canSubmitModel = computed(() => this.modelId().trim() !== '');

  /** Registrar exige haber probado con éxito el modelo elegido, no solo haberlo tipeado. */
  readonly canRegisterModel = computed(
    () => this.canSubmitModel() && this.testResult()?.ok === true
  );

  setModelId(value: string): void {
    this.modelId.set(value);
    this.testResult.set(null);
  }

  readonly closed = output<{ credentialCreated?: boolean; credentialId?: string; providerKey?: string; displayName?: string } | void>();
  readonly registered = output<ModelDeployment>();
  readonly credentialCreated = output<{ id: string; providerKey: string; displayName: string }>();

  ngOnInit(): void {
    void this.store.loadProviders();
  }

  /** Solo `openai-compatible` ofrece URL base sugeridas; el resto no usa el campo. */
  /** Texto de la opción: nombre y, si el modelo no es determinista, la advertencia. */
  modelLabel(model: DiscoveredModel): string {
    const name = model.displayName ?? model.modelId;
    return deterministicSupport(model) === false ? `${name} — ${NON_DETERMINISTIC_LABEL}` : name;
  }

  hasPresets(fieldKey: string): boolean {
    return this.providerKey() === 'openai-compatible' && fieldKey === 'baseUrl';
  }

  onProviderChange(providerKey: string): void {
    this.providerKey.set(providerKey);
    this.fieldValues.set({});
    this.showSecret.set({});
  }

  fieldValue(key: string): string {
    return this.fieldValues()[key] ?? '';
  }

  setFieldValue(key: string, value: string): void {
    this.fieldValues.update((current) => ({ ...current, [key]: value }));
  }

  toggleSecretVisible(key: string): void {
    this.showSecret.update((current) => ({ ...current, [key]: !current[key] }));
  }

  isSecretVisible(key: string): boolean {
    return this.showSecret()[key] ?? false;
  }

  cancel(): void {
    const credId = this.createdCredentialId();
    if (credId) {
      this.closed.emit({
        credentialCreated: true,
        credentialId: credId,
        providerKey: this.providerKey().trim(),
        displayName: this.displayName().trim()
      });
    } else {
      this.closed.emit();
    }
  }

  /** Paso 1: crea la credencial y avanza a selección de modelo. */
  async submitCredential(): Promise<void> {
    if (!this.canSubmitCredential() || this.submitting()) {
      return;
    }
    this.submitting.set(true);
    this.errorMessage.set(null);

    const values = this.fieldValues();
    const configuration: Record<string, string> = {};
    const secrets: Record<string, string> = {};
    for (const field of this.credentialFields()) {
      const value = (values[field.key] ?? '').trim();
      if (value === '') {
        continue;
      }
      if (field.secret) {
        secrets[field.key] = value;
      } else {
        configuration[field.key] = value;
      }
    }

    try {
      const credential = await this.store.createCredential({
        providerKey: this.providerKey().trim(),
        displayName: this.displayName().trim(),
        configuration,
        secrets
      });
      this.createdCredentialId.set(credential.id);
      this.credentialCreated.emit({
        id: credential.id,
        providerKey: this.providerKey().trim(),
        displayName: this.displayName().trim()
      });
      this.submitting.set(false);
      this.step.set('model');
      this.slot.set(this.slotOptions().find((option) => option.occupant === null)?.slot ?? 1);
      if (this.supportsDiscovery()) {
        await this.runDiscovery(credential.id);
      }
    } catch (err: unknown) {
      this.submitting.set(false);
      this.errorMessage.set(problemDetail(err));
    }
  }

  private async runDiscovery(credentialId: string): Promise<void> {
    this.discoveryAttempted.set(false);
    const models = await this.store.discoverModelsFor(credentialId);
    this.discoveredModels.set(models);
    this.discoveryAttempted.set(true);
    const first = this.sortedModels()[0];
    if (first !== undefined && this.modelId().trim() === '') {
      this.modelId.set(first.modelId);
    }
  }

  /** Envía un mensaje fijo al modelo elegido para comprobar credencial y modelo. */
  async testConnection(): Promise<void> {
    const credentialId = this.createdCredentialId();
    if (credentialId === null || !this.canSubmitModel() || this.testing()) {
      return;
    }
    this.testing.set(true);
    this.testResult.set(null);
    try {
      const reply = await this.store.testModel(credentialId, this.modelId().trim());
      this.testResult.set({
        ok: true,
        message: `Conexión operativa. Respuesta del modelo: «${reply.text.trim()}»`
      });
    } catch (err: unknown) {
      this.testResult.set({ ok: false, message: problemDetail(err) });
    } finally {
      this.testing.set(false);
    }
  }

  /** Paso 2: fija el deployment sobre la credencial ya creada. */
  async submitModel(): Promise<void> {
    const credentialId = this.createdCredentialId();
    if (credentialId === null || !this.canRegisterModel() || this.submitting()) {
      return;
    }
    this.submitting.set(true);
    this.errorMessage.set(null);

    try {
      const deployment = await this.store.createDeployment(credentialId, this.modelId().trim(), this.slot());
      this.submitting.set(false);
      this.registered.emit(deployment);
      this.reset();
    } catch (err: unknown) {
      this.submitting.set(false);
      this.errorMessage.set(problemDetail(err));
    }
  }

  private reset(): void {
    this.step.set('credential');
    this.providerKey.set('');
    this.displayName.set('');
    this.fieldValues.set({});
    this.showSecret.set({});
    this.createdCredentialId.set(null);
    this.discoveredModels.set([]);
    this.discoveryAttempted.set(false);
    this.modelId.set('');
    this.slot.set(1);
    this.testResult.set(null);
    this.errorMessage.set(null);
  }
}
