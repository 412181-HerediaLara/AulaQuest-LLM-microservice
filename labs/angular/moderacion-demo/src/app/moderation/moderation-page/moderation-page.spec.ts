import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ConsoleState, DecisionRow, MODERATION_API } from '../moderation-api.service';
import { DEMO_COURSE_COHORT_ID, DEMO_SENDER_ID, MODERATION_CASES } from '../moderation-cases';
import { ModerationPage } from './moderation-page';

const STATE = `${MODERATION_API}/demo/state`;
const HISTORY = `${MODERATION_API}/demo/decisions`;
const OUTAGE = `${MODERATION_API}/demo/outage`;
const DECISIONS = `${MODERATION_API}/v1/decisions`;

function panel(down: { omni?: boolean; llama?: boolean } = {}): ConsoleState {
  return {
    queue_pending: 0,
    routing_mode: 'ROUND_ROBIN',
    providers: [
      { provider: 'omni-moderation', down: !!down.omni, calls: 3, breaker: 'CLOSED', position: 2, timeout_ms: null },
      { provider: 'llama-guard', down: !!down.llama, calls: 2, breaker: 'CLOSED', position: 1, timeout_ms: 1800 },
    ],
  };
}

describe('ModerationPage', () => {
  let fixture: ComponentFixture<ModerationPage>;
  let http: HttpTestingController;
  let page: ModerationPage;

  async function render(state: ConsoleState = panel(), history: DecisionRow[] = []): Promise<void> {
    await TestBed.configureTestingModule({ imports: [ModerationPage], providers: [provideHttpClient(), provideHttpClientTesting()] }).compileComponents();
    fixture = TestBed.createComponent(ModerationPage);
    page = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne(STATE).flush(state);
    http.expectOne((r) => r.url === HISTORY && r.params.get('limit') === '20').flush(history);
    await fixture.whenStable();
    fixture.detectChanges();
  }

  /** httpResource reloads fire on the next change detection: flush them, then render. */
  async function refresh(state: ConsoleState = panel()): Promise<void> {
    fixture.detectChanges();
    http.match(STATE).forEach((r) => r.flush(state));
    http.match((r) => r.url === HISTORY).forEach((r) => r.flush([]));
    await fixture.whenStable();
  }

  const text = () => (fixture.nativeElement as HTMLElement).textContent ?? '';
  const byId = (id: number) => MODERATION_CASES.find((c) => c.id === id)!;

  afterEach(() => {
    // CA6: the console never calls anything outside llm-service's moderation routes (e.g. notifications).
    expect(http.match((r) => !r.url.startsWith(MODERATION_API))).toEqual([]);
    TestBed.resetTestingModule();
  });

  it('sends case 3 with its context and shows BLOCK MEDIUM, provider, latency and the match (CA1, CA2)', async () => {
    await render();
    page.runCase(byId(3));
    const post = http.expectOne(DECISIONS);
    expect(post.request.body.candidate).toBe('sos un pelotudo');
    // Contract 3.0.0: sender_id is required on every request.
    expect(post.request.body.sender_id).toBe(DEMO_SENDER_ID);
    expect(post.request.body.course_cohort_id).toBe(DEMO_COURSE_COHORT_ID);
    expect(post.request.body.context).toEqual([{ position: -1, sender_id: 'alumno-c', text: 'dejá de molestar' }]);
    post.flush({ decision: 'BLOCK', severity: 'MEDIUM', category: 'OFFENSIVE', decision_id: 'd-1', classifier_used: 'omni-moderation', latency_ms: 42 });
    await refresh();
    fixture.detectChanges();

    expect(text()).toContain('BLOCK MEDIUM');
    expect(text()).toContain('OFFENSIVE');
    expect(text()).toContain('omni-moderation');
    expect(text()).toContain('42 ms');
    expect(text()).toContain('✓ Coincide con el caso 3');
  });

  it('case 5 repeats case 3 key, and refuses to run before case 3 (network retry)', async () => {
    await render();
    page.runCase(byId(5));
    http.expectNone(DECISIONS);
    fixture.detectChanges();
    expect(text()).toContain('Primero enviá el caso 3');

    page.runCase(byId(3));
    const first = http.expectOne(DECISIONS);
    first.flush({ decision: 'BLOCK', severity: 'MEDIUM', category: 'OFFENSIVE', decision_id: 'd-1', classifier_used: 'llama-guard', latency_ms: 30 });
    await refresh();
    page.runCase(byId(5));
    const retry = http.expectOne(DECISIONS);
    expect(retry.request.body.idempotency_key).toBe(first.request.body.idempotency_key);
    retry.flush({ decision: 'BLOCK', severity: 'MEDIUM', category: 'OFFENSIVE', decision_id: 'd-1', classifier_used: 'llama-guard', latency_ms: 30 });
  });

  it('case 7 puts every provider down before sending and shows PENDING (CA3)', async () => {
    await render();
    page.runCase(byId(7));
    const reset = http.expectOne(OUTAGE);
    expect(reset.request.method).toBe('PUT');
    expect(reset.request.body).toEqual({ enabled: false });
    reset.flush(panel());
    const down = http.expectOne(OUTAGE);
    expect(down.request.body).toEqual({ enabled: true });
    down.flush(panel({ omni: true, llama: true }));
    http.expectOne(DECISIONS).flush({ decision: 'PENDING', severity: null, category: null, decision_id: null, classifier_used: null, latency_ms: 5 });
    await refresh(panel({ omni: true, llama: true }));
    fixture.detectChanges();

    expect(text()).toContain('PENDING');
    expect(text()).toContain('ninguno (caído)');
    expect(text()).toContain('✓ Coincide con el caso 7');
    expect(text()).toContain('🔴 caído');
  });

  it('case 6 only takes omni down', async () => {
    await render();
    page.runCase(byId(6));
    http.expectOne(OUTAGE).flush(panel());
    const omni = http.expectOne(OUTAGE);
    expect(omni.request.body).toEqual({ enabled: true, provider: 'omni-moderation' });
    omni.flush(panel({ omni: true }));
    http.expectOne(DECISIONS).flush({ decision: 'BLOCK', severity: 'MEDIUM', category: 'OFFENSIVE', decision_id: 'd-6', classifier_used: 'llama-guard', latency_ms: 50 });
    await refresh(panel({ omni: true }));
    fixture.detectChanges();
    expect(text()).toContain('✓ Coincide con el caso 6');
  });

  it('case 1 is not a candidate and never reaches the moderator', async () => {
    await render();
    page.runCase(byId(1));
    http.expectNone(DECISIONS);
    fixture.detectChanges();
    expect(text()).toContain('nunca llega al moderador');
  });

  it('shows the Problem Details detail on 400 and a stack hint when the network fails, without freezing', async () => {
    await render();
    page.candidate.set('hola');
    page.sendForm();
    http.expectOne(DECISIONS).flush({ detail: 'candidate is required' }, { status: 400, statusText: 'Bad Request' });
    fixture.detectChanges();
    expect(text()).toContain('candidate is required');
    expect(page.sending()).toBe(false);

    page.sendForm();
    http.expectOne(DECISIONS).error(new ProgressEvent('error'));
    fixture.detectChanges();
    expect(text()).toContain('scripts/up.sh moderacion');
    expect(page.sending()).toBe(false);
  });

  it('keeps the page alive when the panel and the history fail to load (5xx), and recovers on the next refresh', async () => {
    await TestBed.configureTestingModule({ imports: [ModerationPage], providers: [provideHttpClient(), provideHttpClientTesting()] }).compileComponents();
    fixture = TestBed.createComponent(ModerationPage);
    page = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne(STATE).flush({ detail: 'boom' }, { status: 503, statusText: 'Service Unavailable' });
    http.expectOne((r) => r.url === HISTORY).flush({ detail: 'boom' }, { status: 500, statusText: 'Server Error' });
    await fixture.whenStable();

    expect(() => fixture.detectChanges()).not.toThrow();
    expect(text()).toContain('No hay datos');
    expect(text()).toContain('Todavía no hay decisiones');
    expect(page.anyDown()).toBe(false);

    page.state.reload();
    page.history.reload();
    await refresh(panel({ omni: true }));
    fixture.detectChanges();
    expect(text()).toContain('omni-moderation');
    expect(page.anyDown()).toBe(true);
  });

  it('does not send an empty candidate', async () => {
    await render();
    page.sendForm();
    http.expectNone(DECISIONS);
    expect(page.error()).toContain('Escribí el mensaje candidato');
  });

  it('lists the history with PENDING and its final row, and no student text (CA5)', async () => {
    await render(panel(), [
      { id: 'b2222222-0000', idempotency_key: 'k-777777777777', decision: 'BLOCK', severity: 'MEDIUM', category: 'OFFENSIVE', classifier_used: 'llama-guard', latency_ms: 12, supersedes_id: 'a1111111-0000', created_at: '2026-09-26T21:00:05Z' },
      { id: 'a1111111-0000', idempotency_key: 'k-777777777777', decision: 'PENDING', severity: null, category: null, classifier_used: 'none', latency_ms: 3, supersedes_id: null, created_at: '2026-09-26T21:00:00Z' },
    ]);
    const rows = (fixture.nativeElement as HTMLElement).querySelectorAll('section[aria-labelledby="history-heading"] tbody tr');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('BLOCK');
    expect(rows[0].textContent).toContain('a1111111…');
    expect(rows[1].textContent).toContain('PENDING');
  });

  it('shows the routing mode, each provider order and timeout, and the SIMULADO badge (H13a CA1, CA4)', async () => {
    await render();
    expect(text()).toContain('Round Robin (se turnan)');
    expect(text()).toContain('SIMULADO');
    const rows = (fixture.nativeElement as HTMLElement).querySelectorAll('section[aria-labelledby="providers-heading"] tbody tr');
    expect(rows[0].textContent).toContain('omni-moderation');
    expect(rows[0].textContent).toContain('2.º');
    expect(rows[0].textContent).toContain('general');
    expect(rows[1].textContent).toContain('1.º');
    expect(rows[1].textContent).toContain('1800 ms');
    // The breaker is written, not only coloured.
    expect(rows[0].textContent).toContain('CLOSED');
  });

  it('shows the category of each stored decision, and a dash when there is none (H13a CA2)', async () => {
    await render(panel(), [
      { id: 'b2222222-0000', idempotency_key: 'k-1', decision: 'BLOCK', severity: 'HIGH', category: 'THREAT', classifier_used: 'llama-guard', latency_ms: 12, supersedes_id: null, created_at: '2026-09-26T21:00:05Z' },
      { id: 'a1111111-0000', idempotency_key: 'k-2', decision: 'ALLOW', severity: 'LOW', category: null, classifier_used: 'omni-moderation', latency_ms: 3, supersedes_id: null, created_at: '2026-09-26T21:00:00Z' },
    ]);
    const rows = (fixture.nativeElement as HTMLElement).querySelectorAll('section[aria-labelledby="history-heading"] tbody tr');
    expect(rows[0].textContent).toContain('HIGH');
    expect(rows[0].textContent).toContain('THREAT');
    expect(rows[1].textContent).toContain('LOW');
    expect(rows[1].textContent).not.toMatch(/OFFENSIVE|THREAT/);
  });

  it('does not send twice while a request is in flight (no duplicated transactions)', async () => {
    await render();
    page.candidate.set('hola');
    page.sendForm();
    fixture.detectChanges();
    const button = (fixture.nativeElement as HTMLElement).querySelector('button[type="submit"]') as HTMLButtonElement;
    expect(button.disabled).toBe(true);
    http.expectOne(DECISIONS).flush({ detail: 'boom' }, { status: 503, statusText: 'Service Unavailable' });
    fixture.detectChanges();
    expect(button.disabled).toBe(false);
    expect(text()).toContain('boom');
  });

  it('turns one provider down and back up from the panel', async () => {
    await render();
    page.toggleOutage(true, 'llama-guard');
    const put = http.expectOne(OUTAGE);
    expect(put.request.body).toEqual({ enabled: true, provider: 'llama-guard' });
    put.flush(panel({ llama: true }));
    await refresh(panel({ llama: true }));
    fixture.detectChanges();
    expect(page.anyDown()).toBe(true);
  });
  const press = (key: string) => (fixture.nativeElement as HTMLElement).querySelector('[role="tablist"]')!
    .dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));

  // H13b — the tabs: only the console is alive at first (no admin request); Corpus and Policy come up when chosen.
  it('opens the Corpus and Policy tabs only when chosen, with the arrow keys too, and Home goes back', async () => {
    await render();
    const ADMIN = '/api/llm/admin/moderation';
    expect(http.match((r) => r.url.startsWith(ADMIN))).toEqual([]);
    expect(page.tab()).toBe('console');
    expect((fixture.nativeElement as HTMLElement).querySelectorAll('[role="tab"]').length).toBe(3);

    press('ArrowRight');
    fixture.detectChanges();
    fixture.detectChanges();
    expect(page.tab()).toBe('corpus');
    http.expectOne((r) => r.url === `${ADMIN}/corpus/cases`).flush({ items: [], page: 0, size: 20, total: 0, corpus_version: 1 });
    http.expectOne(`${ADMIN}/corpus/categories`).flush({ items: [] });

    press('ArrowRight');
    fixture.detectChanges();
    fixture.detectChanges();
    expect(page.tab()).toBe('policy');
    http.expectOne(`${ADMIN}/policy/responses`).flush({ providers: [] });
    http.expectOne(`${ADMIN}/policy/versions`).flush({ items: [] });
    http.expectOne(`${ADMIN}/policy/activations`).flush({ items: [] });

    press('ArrowRight');
    fixture.detectChanges();
    expect(page.tab()).toBe('console');
    press('ArrowLeft');
    fixture.detectChanges();
    expect(page.tab()).toBe('policy');
    press('Home');
    fixture.detectChanges();
    expect(page.tab()).toBe('console');
    press('x');
    fixture.detectChanges();
    expect(page.tab()).toBe('console');
    fixture.detectChanges();
    // Coming back to the policy tab (ArrowLeft) asked its data again; nobody answers, and that is fine here.
    http.match((r) => r.url.startsWith(ADMIN));
  });
});
