import { DatePipe, DecimalPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { createIdempotencyKey } from '../../core/idempotency';
import {
  PolicyActivation, PolicyActivationInput, PolicyPreview, PolicyVersion, PolicyVersionInput, PolicyVersions,
  ModerationAdminApiService, ProviderCalibration, ProviderResponsesStatus, Thresholds,
} from '../moderation-admin-api.service';
import { describeAdminProblem } from '../moderation-admin-problem';

/** How often the stored-answers table refreshes while a completion is running in the background. */
export const POLL_MS = 2000;

/** What the ADMIN saw when she asked to complete: the service refuses (409) if the calls missing changed since. */
interface PendingCompletion { provider: string; calls: number; minutes: number | null; }

/**
 * EP-08 / MOD-H13b — Policy tab. Shows the stored provider answers and completes them only after the ADMIN confirms
 * the exact number of calls she saw; calibrates; lists the saved versions and which one is in force; previews a
 * version (difference with the one in force, and the exam against its golden); and activates or goes back. It decides
 * nothing: every refusal comes from the service and is explained, never worked around.
 */
@Component({
  selector: 'app-policy-tab',
  imports: [DecimalPipe, DatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './policy-tab.component.html',
  styleUrl: './policy-tab.component.scss',
})
export class PolicyTab {
  private readonly api = inject(ModerationAdminApiService);
  private pollTimer: ReturnType<typeof setTimeout> | undefined;

  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);

  // stored answers and completion
  readonly responses = signal<ProviderResponsesStatus[]>([]);
  readonly confirming = signal<PendingCompletion | null>(null);
  readonly completing = signal(false);
  readonly completionError = signal<string | null>(null);
  readonly anyRunning = computed(() => this.responses().some((one) => one.running));

  // calibration
  readonly calibration = signal<ProviderCalibration[] | null>(null);
  readonly calibrating = signal(false);
  readonly calibrationError = signal<string | null>(null);
  readonly versionReason = signal('');
  readonly savingVersion = signal(false);
  readonly saveError = signal<string | null>(null);

  // versions, preview, activations
  readonly versions = signal<PolicyVersions>({ items: [] });
  readonly activations = signal<PolicyActivation[]>([]);
  readonly active = computed(() => this.versions().active_version);
  readonly preview = signal<PolicyPreview | null>(null);
  readonly previewing = signal(false);
  readonly previewError = signal<string | null>(null);

  // activation form
  readonly activating = signal<number | null>(null);
  readonly activationReason = signal('');
  readonly exceptionReason = signal('');
  readonly needsException = signal(false);
  readonly activatingNow = signal(false);
  readonly activationError = signal<string | null>(null);
  /** One key per attempt: a retry of the same attempt reuses it, so the service never activates twice. */
  private activationKey = '';

  /** A version can be saved from the calibration only if there is one to take the category map from. */
  readonly canSaveVersion = computed(() => this.calibration() !== null && this.versions().items.length > 0);

  constructor() {
    this.refreshAll();
    inject(DestroyRef).onDestroy(() => clearTimeout(this.pollTimer));
  }

  refreshAll(): void {
    this.refreshResponses();
    this.refreshVersions();
  }

  // ---- stored answers and completion ----

  refreshResponses(): void {
    this.api.responses().subscribe({
      next: (status) => this.setResponses(status.providers),
      error: (err) => this.error.set(describeAdminProblem(err)),
    });
  }

  /** Opens the confirmation with the number of calls on screen now. Nothing is sent yet. */
  askComplete(one: ProviderResponsesStatus): void {
    this.completionError.set(null);
    this.confirming.set({ provider: one.provider, calls: one.missing_calls, minutes: one.estimated_minutes ?? null });
  }

  cancelConfirm(): void {
    this.confirming.set(null);
  }

  /** Sends exactly the calls the ADMIN saw; if they changed, the service answers 409 and the table is refreshed. */
  confirmComplete(): void {
    const pending = this.confirming();
    if (!pending || this.completing()) return;
    this.completing.set(true);
    this.completionError.set(null);
    this.api.complete({ provider: pending.provider, dataset: 'ALL', confirmed_calls: pending.calls }).subscribe({
      next: (status) => {
        this.completing.set(false);
        this.confirming.set(null);
        this.notice.set(`Completando las respuestas de ${pending.provider} en segundo plano.`);
        this.setResponses(status.providers);
      },
      error: (err) => {
        this.completing.set(false);
        this.completionError.set(describeAdminProblem(err));
        this.refreshResponses();
      },
    });
  }

  /** True for the stand-in providers of the demo, so the screen says so instead of looking like a real run. */
  isSimulated(one: ProviderResponsesStatus): boolean {
    return one.model.startsWith('demo');
  }

  stoppedText(reason: ProviderResponsesStatus['stopped_reason']): string {
    return reason === 'RATE_LIMITED' ? 'detenida: el proveedor pidió esperar (429)' : 'detenida: el proveedor no responde';
  }

  // ---- calibration ----

  calibrate(): void {
    if (this.calibrating()) return;
    this.calibrating.set(true);
    this.calibrationError.set(null);
    this.api.calibrate().subscribe({
      next: (result) => {
        this.calibrating.set(false);
        this.calibration.set(result.providers);
      },
      error: (err) => {
        this.calibrating.set(false);
        this.calibration.set(null);
        this.calibrationError.set(describeAdminProblem(err));
      },
    });
  }

  /**
   * Saves what the calibration recommended as a new version, without activating it. The category map is not part of
   * the calibration, so it is taken from the newest saved version; with none, the button is not offered.
   */
  saveVersion(): void {
    const recommended = this.calibration();
    const base = this.newest();
    if (!recommended || !base || this.savingVersion()) return;
    if (!this.versionReason().trim()) {
      this.saveError.set('Escribí el motivo de la versión.');
      return;
    }
    this.savingVersion.set(true);
    this.saveError.set(null);
    this.api.createPolicyVersion(this.versionFrom(recommended, base)).subscribe({
      next: (saved) => {
        this.savingVersion.set(false);
        this.versionReason.set('');
        this.notice.set(`Versión ${saved.version} guardada, sin activar.`);
        this.refreshVersions();
        this.openPreview(saved.version);
      },
      error: (err) => {
        this.savingVersion.set(false);
        this.saveError.set(describeAdminProblem(err));
      },
    });
  }

  // ---- versions and preview ----

  refreshVersions(): void {
    this.api.policyVersions().subscribe({
      next: (result) => this.versions.set(result),
      error: (err) => this.error.set(describeAdminProblem(err)),
    });
    this.api.activations().subscribe({
      next: (result) => this.activations.set(result.items),
      error: (err) => this.error.set(describeAdminProblem(err)),
    });
  }

  openPreview(version: number): void {
    this.previewing.set(true);
    this.previewError.set(null);
    this.api.preview(version).subscribe({
      next: (result) => {
        this.previewing.set(false);
        this.preview.set(result);
      },
      error: (err) => {
        this.previewing.set(false);
        this.preview.set(null);
        this.previewError.set(describeAdminProblem(err));
      },
    });
  }

  closePreview(): void {
    this.preview.set(null);
  }

  // ---- activation ----

  /** Going to a version older than the one in force is a rollback; the service decides, this only words it. */
  isRollback(version: number): boolean {
    const current = this.active();
    return current !== undefined && version < current;
  }

  openActivate(version: number): void {
    this.activating.set(version);
    this.activationReason.set('');
    this.exceptionReason.set('');
    this.activationError.set(null);
    this.activationKey = createIdempotencyKey();
    const shown = this.preview();
    // If the preview already says the exam does not reach the target, ask for the exception reason up front.
    this.needsException.set(shown !== null && shown.version === version && !shown.meets_target);
  }

  cancelActivate(): void {
    this.activating.set(null);
  }

  activate(): void {
    const version = this.activating();
    if (version === null || this.activatingNow()) return;
    if (!this.activationReason().trim()) {
      this.activationError.set('Escribí el motivo.');
      return;
    }
    const exception = this.exceptionReason().trim();
    if (this.needsException() && !exception) {
      this.activationError.set('El examen no cumple: escribí el motivo de la excepción o cancelá.');
      return;
    }
    const body: PolicyActivationInput = {
      version,
      expected_active_version: this.active(),
      reason: this.activationReason().trim(),
      exception_reason: this.needsException() ? exception : undefined,
    };
    this.activatingNow.set(true);
    this.activationError.set(null);
    this.api.activate(body, this.activationKey).subscribe({
      next: (done) => {
        this.activatingNow.set(false);
        this.activating.set(null);
        this.notice.set(done.action === 'ROLLBACK' ? `Se volvió a la versión ${done.policy_version}.` : `Versión ${done.policy_version} activada.`);
        this.refreshVersions();
      },
      error: (err) => {
        this.activatingNow.set(false);
        this.activationError.set(describeAdminProblem(err));
        // The exam did not reach the target: now the ADMIN may give an exception reason, nothing else changes.
        if (err?.error?.error === 'exam_not_met') this.needsException.set(true);
        if (err?.error?.error === 'active_version_changed') this.refreshVersions();
      },
    });
  }

  tagClass(ok: boolean): string {
    return ok ? 'tag tag-ok' : 'tag tag-ko';
  }

  // ---- private ----

  private setResponses(providers: ProviderResponsesStatus[]): void {
    this.responses.set(providers);
    clearTimeout(this.pollTimer);
    if (providers.some((one) => one.running)) {
      this.pollTimer = setTimeout(() => this.refreshResponses(), POLL_MS);
    }
  }

  private newest(): PolicyVersion | undefined {
    const items = this.versions().items;
    return items.reduce<PolicyVersion | undefined>((best, one) => (best === undefined || one.version > best.version ? one : best), undefined);
  }

  /** Thresholds of providers that decide by score come from the calibration; the rest, and the map, from the newest version. */
  private versionFrom(recommended: ProviderCalibration[], base: PolicyVersion): PolicyVersionInput {
    const thresholds: Record<string, Thresholds> = {};
    for (const [provider, value] of Object.entries(base.thresholds)) {
      if (value.media !== undefined && value.alta !== undefined) thresholds[provider] = { media: value.media, alta: value.alta };
    }
    const providerCategories = structuredClone(base.provider_categories);
    for (const one of recommended) {
      if (one.decides_by === 'SCORE' && one.thresholds.media !== undefined && one.thresholds.alta !== undefined) {
        thresholds[one.provider] = { media: one.thresholds.media, alta: one.thresholds.alta };
      }
      if (one.decides_by === 'CATEGORY' && one.provider_categories) providerCategories[one.provider] = one.provider_categories;
    }
    return {
      thresholds,
      provider_categories: providerCategories,
      category_map: structuredClone(base.category_map),
      reason: this.versionReason().trim(),
    };
  }
}
