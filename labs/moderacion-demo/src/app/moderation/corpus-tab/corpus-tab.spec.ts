import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { CorpusCase, CorpusCategory, MODERATION_ADMIN_API } from '../moderation-admin-api.service';
import { CorpusTab, PAGE_SIZE } from './corpus-tab';

const API = MODERATION_ADMIN_API;
const CASES = `${API}/corpus/cases`;
const CATEGORIES = `${API}/corpus/categories`;

function one(over: Partial<CorpusCase> = {}): CorpusCase {
  return {
    id: '45411184-e43c-482c-ab55-b8042245a7f1', case_ref: 'c-001', dataset: 'CALIBRATION', candidate: 'mensaje del corpus',
    context: [], category: 'insult', expected_severity: 'MEDIUM', expected_block: true, doubtful: false, ...over,
  };
}
const CATS: CorpusCategory[] = [
  { category: 'insult', severity: 'MEDIUM', protected: false, calibration_cases: 3, golden_cases: 5 },
  { category: 'threat', severity: 'HIGH', protected: true, calibration_cases: 2, golden_cases: 4 },
  { category: 'colloquial', severity: 'LOW', protected: false, calibration_cases: 1, golden_cases: 1 },
];

describe('CorpusTab', () => {
  let fixture: ComponentFixture<CorpusTab>;
  let tab: CorpusTab;
  let http: HttpTestingController;

  async function render(items: CorpusCase[] = [one()], total = items.length): Promise<void> {
    await TestBed.configureTestingModule({ imports: [CorpusTab], providers: [provideHttpClient(), provideHttpClientTesting()] }).compileComponents();
    fixture = TestBed.createComponent(CorpusTab);
    tab = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne((r) => r.url === CASES).flush({ items, page: 0, size: PAGE_SIZE, total, corpus_version: 7 });
    http.expectOne(CATEGORIES).flush({ items: CATS });
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const text = () => (fixture.nativeElement as HTMLElement).textContent ?? '';
  const rows = () => (fixture.nativeElement as HTMLElement).querySelectorAll('section[aria-labelledby="cases-heading"] tbody tr');

  afterEach(() => {
    // Only llm-service's admin routes (CA6 of the console), and nothing left pending.
    expect(http.match((r) => !r.url.startsWith(API))).toEqual([]);
    http.verify();
    TestBed.resetTestingModule();
  });

  it('lists the cases and the categories with their severity and the number of cases (CA1)', async () => {
    await render();
    expect(rows().length).toBe(1);
    expect(text()).toContain('c-001');
    expect(text()).toContain('versión del corpus 7');
    expect(text()).toContain('threat');
    expect(text()).toContain('Protegida');
    expect(tab.categories().length).toBe(3);
  });

  it('asks again from the first page with only the filters chosen', async () => {
    await render([one()], 45);
    expect(tab.pages()).toBe(3);

    tab.goTo(1);
    const second = http.expectOne((r) => r.url === CASES);
    expect(second.request.params.get('page')).toBe('1');
    second.flush({ items: [one()], page: 1, size: PAGE_SIZE, total: 45, corpus_version: 7 });

    tab.setFilter('severity', 'HIGH');
    const filtered = http.expectOne((r) => r.url === CASES);
    expect(filtered.request.params.get('severity')).toBe('HIGH');
    expect(filtered.request.params.get('page')).toBe('0');
    expect(filtered.request.params.has('dataset')).toBe(false);
    filtered.flush({ items: [], page: 0, size: PAGE_SIZE, total: 0, corpus_version: 7 });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(text()).toContain('No hay casos con esos filtros');
  });

  it('does not ask the service to suggest with fewer than 2 characters, and shows nothing for no matches (CA2)', async () => {
    await render();
    vi.useFakeTimers();
    try {
      tab.onQuery('p');
      vi.advanceTimersByTime(1000);
      http.expectNone((r) => r.url === `${API}/corpus/suggestions`);

      tab.onQuery('pel');
      vi.advanceTimersByTime(300);
      const req = http.expectOne((r) => r.url === `${API}/corpus/suggestions`);
      expect(req.request.params.get('q')).toBe('pel');
      req.flush({ cases: [], categories: [] });
    } finally {
      vi.useRealTimers();
    }
    fixture.detectChanges();
    expect(text()).toContain('Sin coincidencias');
  });

  it('offers edit and delete only for the calibration set; the golden is read only', async () => {
    await render([one(), one({ id: 'g1', case_ref: 'g-001', dataset: 'GOLDEN' })]);
    const buttons = Array.from(rows()[0].querySelectorAll('button')).map((b) => b.textContent?.trim());
    expect(buttons).toEqual(['Editar', 'Eliminar']);
    expect(rows()[1].querySelectorAll('button').length).toBe(0);
    expect(rows()[1].textContent).toContain('solo lectura');
  });

  it('choosing a category fills in its severity; creating a case sends the reason and expected_block (CA3)', async () => {
    await render();
    tab.startCreate();
    tab.formCandidate.set('sé dónde vivís');
    tab.formContextMinus1.set('dejá de molestar');
    tab.onCategory('threat');
    expect(tab.formSeverity()).toBe('HIGH');
    tab.formReason.set('amenaza velada nueva');
    tab.save();

    const post = http.expectOne(CASES);
    expect(post.request.method).toBe('POST');
    expect(post.request.body).toEqual({
      candidate: 'sé dónde vivís',
      context: [{ position: -1, sender_id: 'a1', text: 'dejá de molestar' }],
      category: 'threat', expected_severity: 'HIGH', expected_block: true, doubtful: false, reason: 'amenaza velada nueva',
    });
    post.flush({ case: one({ case_ref: 'c-061' }), corpus_version: 8 }, { status: 201, statusText: 'Created' });
    http.expectOne((r) => r.url === CASES).flush({ items: [one()], page: 0, size: PAGE_SIZE, total: 1, corpus_version: 8 });
    http.expectOne(CATEGORIES).flush({ items: CATS });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(text()).toContain('Caso c-061 guardado');
    expect(tab.formOpen()).toBe(false);
  });

  it('keeps what the ADMIN typed and shows the reason when the service refuses with 422', async () => {
    await render();
    tab.startCreate();
    tab.formCandidate.set('mensaje que ya está en el golden');
    tab.onCategory('insult');
    tab.formReason.set('prueba');
    tab.save();
    http.expectOne(CASES).flush(
      { error: 'golden_overlap', detail: 'El mensaje ya está en el golden set' },
      { status: 422, statusText: 'Unprocessable Entity' },
    );
    fixture.detectChanges();

    expect(text()).toContain('El mensaje ya está en el golden set');
    expect(tab.formCandidate()).toBe('mensaje que ya está en el golden');
    expect(tab.formOpen()).toBe(true);
    expect(tab.saving()).toBe(false);
  });

  it('refuses locally to save without a candidate, a category or a reason, and does not call the service', async () => {
    await render();
    tab.startCreate();
    tab.save();
    expect(tab.formError()).toContain('mensaje candidato');
    tab.formCandidate.set('x');
    tab.save();
    expect(tab.formError()).toContain('categoría');
    tab.onCategory('insult');
    tab.save();
    expect(tab.formError()).toContain('motivo');
    http.expectNone(CASES);
  });

  it('does not send twice while a save is in flight (no duplicated transactions)', async () => {
    await render();
    tab.startCreate();
    tab.formCandidate.set('hola');
    tab.onCategory('colloquial');
    tab.formReason.set('prueba');
    tab.save();
    tab.save();
    const calls = http.match(CASES).filter((r) => r.request.method === 'POST');
    expect(calls.length).toBe(1);
    calls[0].flush({ detail: 'caído' }, { status: 503, statusText: 'Service Unavailable' });
    expect(tab.saving()).toBe(false);
  });

  it('edits a case keeping who said each context message, and sends only the case id in the path', async () => {
    const existing = one({ context: [{ position: -1, sender_id: 'a2', text: '¿cómo te fue?' }], notes: 'spike' });
    await render([existing]);
    tab.startEdit(existing);
    expect(tab.formContextMinus1()).toBe('¿cómo te fue?');
    tab.formReason.set('corrección');
    tab.save();
    const patch = http.expectOne(`${CASES}/${existing.id}`);
    expect(patch.request.method).toBe('PATCH');
    expect(patch.request.body.context).toEqual([{ position: -1, sender_id: 'a2', text: '¿cómo te fue?' }]);
    expect(patch.request.body.notes).toBe('spike');
    patch.flush({ case: existing, corpus_version: 9 });
    http.expectOne((r) => r.url === CASES).flush({ items: [existing], page: 0, size: PAGE_SIZE, total: 1, corpus_version: 9 });
    http.expectOne(CATEGORIES).flush({ items: CATS });
  });

  it('deleting needs a reason, and the reason travels with the request', async () => {
    const existing = one();
    await render([existing]);
    tab.askDelete(existing);
    tab.confirmDelete();
    expect(tab.deleteError()).toContain('motivo');
    http.expectNone(`${CASES}/${existing.id}`);

    tab.deleteReason.set('duplicado');
    tab.confirmDelete();
    const del = http.expectOne(`${CASES}/${existing.id}`);
    expect(del.request.method).toBe('DELETE');
    expect(del.request.body).toEqual({ reason: 'duplicado' });
    del.flush({ case: existing, corpus_version: 10 });
    http.expectOne((r) => r.url === CASES).flush({ items: [], page: 0, size: PAGE_SIZE, total: 0, corpus_version: 10 });
    http.expectOne(CATEGORIES).flush({ items: CATS });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(text()).toContain('Caso c-001 eliminado');
  });

  it('shows a clear message, and does not freeze, when the admin routes answer 403', async () => {
    await TestBed.configureTestingModule({ imports: [CorpusTab], providers: [provideHttpClient(), provideHttpClientTesting()] }).compileComponents();
    fixture = TestBed.createComponent(CorpusTab);
    tab = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne((r) => r.url === CASES).flush({ detail: 'Requiere rol ADMIN' }, { status: 403, statusText: 'Forbidden' });
    http.expectOne(CATEGORIES).flush({ detail: 'Requiere rol ADMIN' }, { status: 403, statusText: 'Forbidden' });
    fixture.detectChanges();
    expect(text()).toContain('identidad de ADMIN');
    expect(tab.loading()).toBe(false);
  });
});
