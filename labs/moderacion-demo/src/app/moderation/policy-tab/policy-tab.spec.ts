import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import {
  MODERATION_ADMIN_API, PolicyActivation, PolicyPreview, PolicyVersion, ProviderResponsesStatus,
} from '../moderation-admin-api.service';
import { PolicyTab } from './policy-tab';

const API = `${MODERATION_ADMIN_API}/policy`;

function provider(over: Partial<ProviderResponsesStatus> = {}): ProviderResponsesStatus {
  return {
    provider: 'llama-guard', model: 'demo-simulado', stored: 0, missing_calls: 160, missing_by_dataset: { CALIBRATION: 60, GOLDEN: 100 },
    running: false, ...over,
  };
}

function version(number: number, over: Partial<PolicyVersion> = {}): PolicyVersion {
  return {
    version: number, policy_hash: 'abc', corpus_policy: { insult: 'MEDIUM' },
    thresholds: { default: { media: 0.5, alta: 0.85 }, 'omni-moderation': { media: 0.86, alta: 0.92 } },
    provider_categories: { 'llama-guard': { INSULT: 'MEDIUM' } }, category_map: { insult: 'INSULT', colloquial: 'none' },
    golden_version: 1, reason: 'copia del yml', actor: 'u', created_at: '2026-10-12T07:00:00Z', ...over,
  };
}

function preview(over: Partial<PolicyPreview> = {}): PolicyPreview {
  return {
    version: 2, golden_version: 1, diff: [{ kind: 'THRESHOLD', key: 'omni-moderation.media', from: '0.86', to: '0.9' }],
    exams: [{ provider: 'llama-guard', decides: true, cases: 100, blocking: 40, blocked: 10, severity_hits: 10, false_positives: ['g-003'], missed_blocks: ['g-010', 'g-011'] }],
    meets_target: false, ...over,
  };
}

const ACTIVATION: PolicyActivation = { id: 1, policy_version: 2, action: 'ACTIVATE', actor: 'u', reason: 'r', created_at: '2026-10-12T08:00:00Z' };

describe('PolicyTab', () => {
  let fixture: ComponentFixture<PolicyTab>;
  let tab: PolicyTab;
  let http: HttpTestingController;

  async function render(opts: { providers?: ProviderResponsesStatus[]; versions?: PolicyVersion[]; active?: number } = {}): Promise<void> {
    await TestBed.configureTestingModule({ imports: [PolicyTab], providers: [provideHttpClient(), provideHttpClientTesting()] }).compileComponents();
    fixture = TestBed.createComponent(PolicyTab);
    tab = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne(`${API}/responses`).flush({ providers: opts.providers ?? [provider()] });
    http.expectOne(`${API}/versions`).flush({ active_version: opts.active, items: opts.versions ?? [] });
    http.expectOne(`${API}/activations`).flush({ items: [] });
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const text = () => (fixture.nativeElement as HTMLElement).textContent ?? '';

  afterEach(() => {
    // Only llm-service's admin routes (CA6 of the console), and nothing left pending.
    expect(http.match((r) => !r.url.startsWith(MODERATION_ADMIN_API))).toEqual([]);
    http.verify();
    TestBed.resetTestingModule();
  });

  it('shows the stored answers per provider, says SIMULADO for the demo ones, and the pace when there is one (CA4)', async () => {
    await render({ providers: [provider({ calls_per_minute: 6000, estimated_minutes: 0.03 }), provider({ provider: 'omni-moderation', model: 'omni-2024' })] });
    expect(text()).toContain('llama-guard');
    expect(text()).toContain('SIMULADO');
    expect(text()).toContain('6000/min');
    expect(text()).toContain('sin ritmo configurado');
    const badges = (fixture.nativeElement as HTMLElement).querySelectorAll('.badge-sim');
    expect(badges.length).toBe(1);
  });

  it('never calls the service to complete until the ADMIN confirms the exact number of calls she saw (CA4)', async () => {
    await render();
    tab.askComplete(provider());
    fixture.detectChanges();
    http.expectNone(`${API}/responses/completions`);
    expect(text()).toContain('Confirmá antes de completar');
    expect(text()).toContain('160');

    tab.confirmComplete();
    const post = http.expectOne(`${API}/responses/completions`);
    expect(post.request.body).toEqual({ provider: 'llama-guard', dataset: 'ALL', confirmed_calls: 160 });
    post.flush({ providers: [provider({ running: true })] }, { status: 202, statusText: 'Accepted' });
    fixture.detectChanges();
    expect(text()).toContain('completando');
    expect(tab.anyRunning()).toBe(true);
    tab.cancelConfirm();
  });

  it('words the confirmation in singular or plural, and shows an estimate only when it is worth saying', async () => {
    await render();
    tab.askComplete(provider({ missing_calls: 1, estimated_minutes: 0.03 }));
    fixture.detectChanges();
    expect(text()).toContain('Se va a hacer 1 llamada a llama-guard');
    expect(text()).toContain('Confirmar 1 llamada');
    expect(text()).not.toContain('unos 0 min');

    tab.askComplete(provider({ missing_calls: 160, estimated_minutes: 80 }));
    fixture.detectChanges();
    expect(text()).toContain('Se van a hacer 160 llamadas a llama-guard (unos 80 min)');
    expect(text()).toContain('Confirmar 160 llamadas');
    tab.cancelConfirm();
  });

  it('cancelling the confirmation sends nothing; and a 409 because the calls changed refreshes the table', async () => {
    await render();
    tab.askComplete(provider());
    tab.cancelConfirm();
    http.expectNone(`${API}/responses/completions`);

    tab.askComplete(provider());
    tab.confirmComplete();
    http.expectOne(`${API}/responses/completions`).flush(
      { error: 'missing_calls_changed', missing_calls: 150 }, { status: 409, statusText: 'Conflict' },
    );
    http.expectOne(`${API}/responses`).flush({ providers: [provider({ missing_calls: 150 })] });
    fixture.detectChanges();
    expect(text()).toContain('ahora 150');
    expect(tab.completing()).toBe(false);
  });

  it('keeps polling the stored answers while a completion runs, and stops when it ends', async () => {
    vi.useFakeTimers();
    try {
      await TestBed.configureTestingModule({ imports: [PolicyTab], providers: [provideHttpClient(), provideHttpClientTesting()] }).compileComponents();
      fixture = TestBed.createComponent(PolicyTab);
      tab = fixture.componentInstance;
      http = TestBed.inject(HttpTestingController);
      fixture.detectChanges();
      http.expectOne(`${API}/responses`).flush({ providers: [provider({ running: true })] });
      http.expectOne(`${API}/versions`).flush({ items: [] });
      http.expectOne(`${API}/activations`).flush({ items: [] });
      expect(tab.anyRunning()).toBe(true);

      vi.advanceTimersByTime(2100);
      http.expectOne(`${API}/responses`).flush({ providers: [provider({ running: false, missing_calls: 0, stored: 160 })] });
      expect(tab.anyRunning()).toBe(false);
      vi.advanceTimersByTime(10_000);
      http.expectNone(`${API}/responses`);
    } finally {
      vi.useRealTimers();
    }
  });

  it('calibrates and shows the table per provider; with missing answers it names them and shows no table (CA5)', async () => {
    await render({ versions: [version(1)] });
    tab.calibrate();
    http.expectOne(`${API}/calibrations`).flush({ providers: [
      { provider: 'llama-guard', decides_by: 'CATEGORY', thresholds: { media: 0.5, alta: 0.85 }, tally: { blocked: 9, blocking: 24, false_positives: 2 }, matches_active: true },
    ] });
    fixture.detectChanges();
    expect(text()).toContain('9 de 24');
    expect(text()).toContain('categoría');

    tab.calibrate();
    http.expectOne(`${API}/calibrations`).flush(
      { error: 'responses_missing', missing: { 'llama-guard': 4 } }, { status: 409, statusText: 'Conflict' },
    );
    fixture.detectChanges();
    expect(text()).toContain('llama-guard: 4');
    expect(tab.calibration()).toBeNull();
  });

  it('saves the calibration as a version taking the category map from the newest one, and then previews it', async () => {
    await render({ versions: [version(1), version(2)] });
    tab.calibrate();
    http.expectOne(`${API}/calibrations`).flush({ providers: [
      { provider: 'omni-moderation', decides_by: 'SCORE', thresholds: { media: 0.9, alta: 0.95 }, tally: { blocked: 2, blocking: 24, false_positives: 0 }, matches_active: false },
    ] });
    tab.saveVersion();
    expect(tab.saveError()).toContain('motivo');
    http.expectNone(`${API}/versions`);

    tab.versionReason.set('calibrada con lo guardado');
    tab.saveVersion();
    const post = http.expectOne((r) => r.url === `${API}/versions` && r.method === 'POST');
    expect(post.request.body.category_map).toEqual({ insult: 'INSULT', colloquial: 'none' });
    expect(post.request.body.thresholds['omni-moderation']).toEqual({ media: 0.9, alta: 0.95 });
    expect(post.request.body.thresholds.default).toEqual({ media: 0.5, alta: 0.85 });
    expect(post.request.body.reason).toBe('calibrada con lo guardado');
    post.flush(version(3), { status: 201, statusText: 'Created' });
    http.expectOne((r) => r.url === `${API}/versions` && r.method === 'GET').flush({ items: [version(1), version(2), version(3)] });
    http.expectOne(`${API}/activations`).flush({ items: [] });
    http.expectOne(`${API}/versions/3/preview`).flush(preview({ version: 3 }));
    fixture.detectChanges();
    expect(text()).toContain('Versión 3 guardada, sin activar');
  });

  it('does not offer to save a version when there is none to take the category map from', async () => {
    await render({ versions: [] });
    tab.calibrate();
    http.expectOne(`${API}/calibrations`).flush({ providers: [] });
    fixture.detectChanges();
    expect(tab.canSaveVersion()).toBe(false);
    expect(text()).toContain('la primera se guarda por la API');
  });

  it('previews a version: the difference and the exam by case reference, without any text (CA5)', async () => {
    await render({ versions: [version(1), version(2)], active: 1 });
    tab.openPreview(2);
    http.expectOne(`${API}/versions/2/preview`).flush(preview());
    fixture.detectChanges();
    expect(text()).toContain('el examen no cumple');
    expect(text()).toContain('omni-moderation.media');
    expect(text()).toContain('g-003');
    expect(text()).toContain('g-010, g-011');
    expect(text()).toContain('nunca muestra texto');
  });

  it('shows the error when the preview is refused for lack of answers', async () => {
    await render({ versions: [version(1)] });
    tab.openPreview(1);
    http.expectOne(`${API}/versions/1/preview`).flush(
      { error: 'responses_missing', missing: { 'omni-moderation': 3 } }, { status: 409, statusText: 'Conflict' },
    );
    fixture.detectChanges();
    expect(text()).toContain('omni-moderation: 3');
    expect(tab.preview()).toBeNull();
  });

  it('marks the version in force, and words an older one as going back (CA6)', async () => {
    await render({ versions: [version(1), version(2)], active: 2 });
    expect(text()).toContain('Rige la versión');
    expect(text()).toContain('VIGENTE');
    expect(tab.isRollback(1)).toBe(true);
    expect(tab.isRollback(2)).toBe(false);
    expect(text()).toContain('Volver a esta');
  });

  it('activates sending the Idempotency-Key and the version she saw in force, and refreshes (CA6)', async () => {
    await render({ versions: [version(1), version(2)], active: 1 });
    tab.openActivate(2);
    tab.activate();
    expect(tab.activationError()).toContain('motivo');

    tab.activationReason.set('mejor examen');
    tab.activate();
    const post = http.expectOne(`${API}/activations`);
    expect(post.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(post.request.body).toEqual({ version: 2, expected_active_version: 1, reason: 'mejor examen' });
    post.flush(ACTIVATION, { status: 201, statusText: 'Created' });
    http.expectOne(`${API}/versions`).flush({ active_version: 2, items: [version(1), version(2)] });
    http.expectOne(`${API}/activations`).flush({ items: [ACTIVATION] });
    fixture.detectChanges();
    expect(text()).toContain('Versión 2 activada');
    expect(tab.activating()).toBeNull();
  });

  it('when the exam is not met the service refuses with 422; then an exception reason is asked and sent, with the same key', async () => {
    await render({ versions: [version(1), version(2)], active: 1 });
    tab.openActivate(2);
    tab.activationReason.set('prueba');
    tab.activate();
    const first = http.expectOne(`${API}/activations`);
    const key = first.request.headers.get('Idempotency-Key');
    first.flush({ error: 'exam_not_met' }, { status: 422, statusText: 'Unprocessable Entity' });
    fixture.detectChanges();
    expect(text()).toContain('motivo de excepción');
    expect(tab.needsException()).toBe(true);

    tab.activate();
    expect(tab.activationError()).toContain('excepción');
    http.expectNone(`${API}/activations`);

    tab.exceptionReason.set('muestra chica en el golden');
    tab.activate();
    const second = http.expectOne(`${API}/activations`);
    expect(second.request.headers.get('Idempotency-Key')).toBe(key);
    expect(second.request.body.exception_reason).toBe('muestra chica en el golden');
    second.flush({ ...ACTIVATION, exception_reason: 'muestra chica en el golden' }, { status: 201, statusText: 'Created' });
    http.expectOne(`${API}/versions`).flush({ active_version: 2, items: [version(1), version(2)] });
    http.expectOne(`${API}/activations`).flush({ items: [ACTIVATION] });
  });

  it('asks for the exception reason up front when the preview already says the exam does not meet the target', async () => {
    await render({ versions: [version(1), version(2)], active: 1 });
    tab.openPreview(2);
    http.expectOne(`${API}/versions/2/preview`).flush(preview({ meets_target: false }));
    tab.openActivate(2);
    expect(tab.needsException()).toBe(true);
    tab.cancelActivate();
    expect(tab.activating()).toBeNull();
  });

  it('a 409 because the version in force changed reloads the versions and explains it', async () => {
    await render({ versions: [version(1), version(2)], active: 1 });
    tab.openActivate(2);
    tab.activationReason.set('prueba');
    tab.activate();
    http.expectOne(`${API}/activations`).flush({ error: 'active_version_changed' }, { status: 409, statusText: 'Conflict' });
    http.expectOne(`${API}/versions`).flush({ active_version: 2, items: [version(1), version(2)] });
    http.expectOne(`${API}/activations`).flush({ items: [] });
    fixture.detectChanges();
    expect(text()).toContain('cambió mientras mirabas');
    expect(tab.activatingNow()).toBe(false);
  });

  it('does not send two activations while one is in flight (no duplicated transactions)', async () => {
    await render({ versions: [version(1), version(2)], active: 1 });
    tab.openActivate(2);
    tab.activationReason.set('prueba');
    tab.activate();
    tab.activate();
    const calls = http.match(`${API}/activations`).filter((r) => r.request.method === 'POST');
    expect(calls.length).toBe(1);
    calls[0].flush({ detail: 'caído' }, { status: 503, statusText: 'Service Unavailable' });
    expect(tab.activatingNow()).toBe(false);
  });

  it('shows a clear message, and does not freeze, when the admin routes answer 403', async () => {
    await TestBed.configureTestingModule({ imports: [PolicyTab], providers: [provideHttpClient(), provideHttpClientTesting()] }).compileComponents();
    fixture = TestBed.createComponent(PolicyTab);
    tab = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    for (const url of [`${API}/responses`, `${API}/versions`, `${API}/activations`]) {
      http.expectOne(url).flush({ detail: 'Requiere rol ADMIN' }, { status: 403, statusText: 'Forbidden' });
    }
    fixture.detectChanges();
    expect(text()).toContain('identidad de ADMIN');
    expect(tab.completing()).toBe(false);
  });
});
