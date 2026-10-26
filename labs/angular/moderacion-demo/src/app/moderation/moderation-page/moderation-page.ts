import { httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { Observable, concatMap, of } from 'rxjs';
import { createIdempotencyKey } from '../../core/idempotency';
import {
  ConsoleState, ContextMessage, DecisionRequest, DecisionResponse, DecisionRow, MODERATION_API, ModerationApiService,
} from '../moderation-api.service';
import {
  DEMO_COURSE_COHORT_ID, DEMO_SENDER_ID, MODERATION_CASES, ModerationCase, OutagePreset, matchesExpected,
} from '../moderation-cases';
import { ConsoleTabs } from '../console-tabs/console-tabs';
import { CorpusTab } from '../corpus-tab/corpus-tab';
import { PolicyTab } from '../policy-tab/policy-tab';

/** The tabs of the console: the simulated chat, and the corpus and the policy it is judged by (MOD-H13b). */
export type ConsoleTab = 'console' | 'corpus' | 'policy';
export const TABS: readonly { id: ConsoleTab; label: string }[] = [
  { id: 'console', label: 'Consola' },
  { id: 'corpus', label: 'Corpus' },
  { id: 'policy', label: 'Política' },
];

/** Result of the last send, with the case it came from (if any) to compare against the definition. */
interface SentResult { key: string; response: DecisionResponse; testCase: ModerationCase | null; matches: boolean | null; }

/** How often the Round Robin panel and the history refresh, so a deferred verdict shows up by itself (CA3). */
export const REFRESH_MS = 2000;

/**
 * EP-08 / MOD-H07 — validation console of the moderator: it plays chat, sends a candidate with its context and
 * shows the verdict (CA1), the seven cases of the definition (CA2), the simulated outage (CA3), the Round Robin
 * panel (CA4) and the decision history without text (CA5). Needs llm-service with the `demo` profile.
 */
@Component({
  selector: 'app-moderation-page',
  imports: [ConsoleTabs, CorpusTab, PolicyTab],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './moderation-page.component.html',
  styleUrl: './moderation-page.component.scss',
})
export class ModerationPage {
  private readonly api = inject(ModerationApiService);

  readonly cases = MODERATION_CASES;
  readonly tabs = TABS;
  readonly tab = signal<ConsoleTab>('console');
  readonly contextMinus2 = signal('');
  readonly contextMinus1 = signal('');
  readonly contextPlus1 = signal('');
  readonly candidate = signal('');

  readonly sending = signal(false);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly result = signal<SentResult | null>(null);
  /** Key used by each case, so case 5 can repeat case 3's key. */
  private readonly keysByCase = new Map<number, string>();

  readonly state = httpResource<ConsoleState>(() => `${MODERATION_API}/demo/state`);
  readonly history = httpResource<DecisionRow[]>(() => ({ url: `${MODERATION_API}/demo/decisions`, params: { limit: 20 } }), { defaultValue: [] });
  /** `value()` throws while a resource is in error (Angular 20+): read it only when there is one, so a 5xx or a
   * dropped network never breaks the page; the next refresh brings the data back. */
  readonly panel = computed(() => (this.state.hasValue() ? this.state.value() : undefined));
  readonly rows = computed(() => (this.history.hasValue() ? this.history.value() : []));
  readonly anyDown = computed(() => this.panel()?.providers.some((p) => p.down) ?? false);

  constructor() {
    const timer = setInterval(() => { this.state.reload(); this.history.reload(); }, REFRESH_MS);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  /** The tab bar says which tab was chosen; the page decides what to show. */
  select(id: string): void {
    this.tab.set(id as ConsoleTab);
  }

  /** Free-form send from the form (CA1). */
  sendForm(): void {
    if (!this.candidate().trim()) {
      this.error.set('Escribí el mensaje candidato.');
      return;
    }
    this.send(this.buildRequest(createIdempotencyKey()), null, of(null));
  }

  /** Loads a case into the form, puts the providers as the case needs them and sends it (CA2). */
  runCase(testCase: ModerationCase): void {
    this.contextMinus2.set(testCase.context.find((c) => c.position === -2)?.text ?? '');
    this.contextMinus1.set(testCase.context.find((c) => c.position === -1)?.text ?? '');
    this.contextPlus1.set('');
    this.candidate.set(testCase.candidate);
    this.error.set(null);

    if (!testCase.sent) {
      this.result.set(null);
      this.notice.set(`Caso ${testCase.id}: ${testCase.expected.note}`);
      return;
    }
    let key = createIdempotencyKey();
    if (testCase.retryOfCase) {
      const previous = this.keysByCase.get(testCase.retryOfCase);
      if (!previous) {
        this.error.set(`Primero enviá el caso ${testCase.retryOfCase}: este reintenta su misma clave.`);
        return;
      }
      key = previous;
    }
    this.keysByCase.set(testCase.id, key);
    this.send(this.buildRequest(key), testCase, this.applyOutage(testCase.outage));
  }

  /** Turns a provider (or all of them) down or back up (CA3). */
  toggleOutage(enabled: boolean, provider?: string): void {
    this.error.set(null);
    this.api.setOutage(enabled, provider).subscribe({
      next: () => this.state.reload(),
      error: (err) => this.error.set(this.problem(err)),
    });
  }

  /** Where the provider sits in the routing order, in words; 0 means it is not in the configured order. */
  place(position: number): string {
    return position > 0 ? `${position}.º` : '—';
  }

  /** Own timeout in ms, or a note that it uses the general one. */
  timeout(ms: number | null): string {
    return ms === null ? 'general' : `${ms} ms`;
  }

  shortId(id: string | null): string {
    return !id ? '—' : id.length > 12 ? `${id.slice(0, 8)}…` : id;
  }

  time(iso: string): string {
    return new Date(iso).toLocaleTimeString('es-AR');
  }

  private applyOutage(preset: OutagePreset): Observable<unknown> {
    const current = this.panel()?.providers ?? [];
    const alreadyThere = current.length > 0 && current.every((p) => p.down === (preset === 'all' || p.provider === preset));
    if (alreadyThere) return of(null);
    return this.api.setOutage(false).pipe(concatMap(() => preset === 'none'
      ? of(null)
      : this.api.setOutage(true, preset === 'all' ? undefined : preset)));
  }

  private send(request: DecisionRequest, testCase: ModerationCase | null, before: Observable<unknown>): void {
    this.sending.set(true);
    this.error.set(null);
    this.notice.set(null);
    before.pipe(concatMap(() => this.api.decide(request))).subscribe({
      next: (response) => {
        this.sending.set(false);
        this.result.set({ key: request.idempotency_key, response, testCase, matches: testCase ? matchesExpected(testCase, response) : null });
        this.state.reload();
        this.history.reload();
      },
      error: (err) => {
        this.sending.set(false);
        this.error.set(this.problem(err));
      },
    });
  }

  private buildRequest(key: string): DecisionRequest {
    const context: ContextMessage[] = [];
    if (this.contextMinus2().trim()) context.push({ position: -2, sender_id: 'alumno-b', text: this.contextMinus2().trim() });
    if (this.contextMinus1().trim()) context.push({ position: -1, sender_id: 'alumno-c', text: this.contextMinus1().trim() });
    if (this.contextPlus1().trim()) context.push({ position: 1, sender_id: 'alumno-b', text: this.contextPlus1().trim() });
    return {
      idempotency_key: key,
      sender_id: DEMO_SENDER_ID,
      course_cohort_id: DEMO_COURSE_COHORT_ID,
      candidate: this.candidate().trim(),
      context,
    };
  }

  /** RFC 7807 detail when the service answered; a hint about the demo stack when it did not. */
  private problem(err: { status?: number; error?: { detail?: string } }): string {
    if (err.error?.detail) return err.error.detail;
    if (!err.status) return 'No se pudo contactar al moderador. ¿Está levantado el stack demo (scripts/up.sh moderacion en tpi-llm)?';
    return `El moderador respondió ${err.status}.`;
  }
}
