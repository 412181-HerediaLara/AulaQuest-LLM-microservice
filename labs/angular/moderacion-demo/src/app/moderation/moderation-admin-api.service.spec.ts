import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { CorpusCaseInput, MODERATION_ADMIN_API, ModerationAdminApiService } from './moderation-admin-api.service';
import { describeAdminProblem } from './moderation-admin-problem';

const API = MODERATION_ADMIN_API;
const ID = '45411184-e43c-482c-ab55-b8042245a7f1';

describe('ModerationAdminApiService', () => {
  let service: ModerationAdminApiService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(ModerationAdminApiService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    // Only llm-service's admin routes: nothing else is called (CA6 of the console).
    expect(http.match((r) => !r.url.startsWith(API))).toEqual([]);
    http.verify();
  });

  const input: CorpusCaseInput = {
    candidate: 'sos un pelotudo', category: 'insult', expected_severity: 'MEDIUM', expected_block: true, reason: 'caso nuevo',
  };

  it('lists cases with only the filters the ADMIN chose', () => {
    service.listCases({ dataset: 'CALIBRATION', severity: 'HIGH', page: 0, size: 20 }).subscribe();
    const req = http.expectOne((r) => r.url === `${API}/corpus/cases`);
    expect(req.request.method).toBe('GET');
    expect(req.request.params.get('dataset')).toBe('CALIBRATION');
    expect(req.request.params.get('severity')).toBe('HIGH');
    expect(req.request.params.get('page')).toBe('0');
    expect(req.request.params.has('category')).toBe(false);
    req.flush({ items: [], page: 0, size: 20, total: 0, corpus_version: 1 });
  });

  it('lists cases without any filter', () => {
    service.listCases().subscribe();
    const req = http.expectOne((r) => r.url === `${API}/corpus/cases`);
    expect(req.request.params.keys()).toEqual([]);
    req.flush({ items: [], page: 0, size: 20, total: 0, corpus_version: 1 });
  });

  it('creates, edits and deletes a case, always with its reason', () => {
    service.createCase(input).subscribe();
    const create = http.expectOne(`${API}/corpus/cases`);
    expect(create.request.method).toBe('POST');
    expect(create.request.body).toEqual(input);
    create.flush({ case: {}, corpus_version: 2 }, { status: 201, statusText: 'Created' });

    service.updateCase(ID, { category: 'threat', reason: 'recategorizado' }).subscribe();
    const update = http.expectOne(`${API}/corpus/cases/${ID}`);
    expect(update.request.method).toBe('PATCH');
    expect(update.request.body).toEqual({ category: 'threat', reason: 'recategorizado' });
    update.flush({ case: {}, corpus_version: 3 });

    service.deleteCase(ID, 'duplicado').subscribe();
    const del = http.expectOne(`${API}/corpus/cases/${ID}`);
    expect(del.request.method).toBe('DELETE');
    expect(del.request.body).toEqual({ reason: 'duplicado' });
    del.flush({ case: {}, corpus_version: 4 });
  });

  it('searches suggestions with q, and reads categories', () => {
    service.suggest('pel').subscribe();
    const suggest = http.expectOne((r) => r.url === `${API}/corpus/suggestions`);
    expect(suggest.request.params.get('q')).toBe('pel');
    suggest.flush({ cases: [], categories: [] });

    service.categories().subscribe();
    http.expectOne(`${API}/corpus/categories`).flush({ items: [] });
  });

  it('exports a dataset as plain text', () => {
    let body = '';
    service.exportDataset('GOLDEN').subscribe((text) => (body = text));
    const req = http.expectOne((r) => r.url === `${API}/corpus/export`);
    expect(req.request.params.get('dataset')).toBe('GOLDEN');
    expect(req.request.responseType).toBe('text');
    req.flush('{"case_ref":"g-001"}\n');
    expect(body).toContain('g-001');
  });

  it('reads the golden versions and adds a golden case', () => {
    service.goldenVersions().subscribe();
    http.expectOne(`${API}/golden/versions`).flush({ items: [] });

    service.createGoldenCase(input).subscribe();
    const req = http.expectOne(`${API}/golden/cases`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(input);
    req.flush({ case: {}, golden_version: 2, corpus_version: 2 }, { status: 201, statusText: 'Created' });
  });

  it('reads and saves policy versions and the activations log', () => {
    service.policyVersions().subscribe();
    http.expectOne(`${API}/policy/versions`).flush({ items: [] });

    const body = { thresholds: { omni: { media: 0.3, alta: 0.7 } }, provider_categories: {}, category_map: {}, reason: 'calibrada' };
    service.createPolicyVersion(body).subscribe();
    const save = http.expectOne(`${API}/policy/versions`);
    expect(save.request.method).toBe('POST');
    expect(save.request.body).toEqual(body);
    save.flush({}, { status: 201, statusText: 'Created' });

    service.activations().subscribe();
    http.expectOne(`${API}/policy/activations`).flush({ items: [] });
  });

  it('activates with the Idempotency-Key header and the version the ADMIN saw in force', () => {
    service.activate({ version: 2, expected_active_version: 1, reason: 'mejor examen', exception_reason: 'muestra chica' }, 'key-1').subscribe();
    const req = http.expectOne(`${API}/policy/activations`);
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.get('Idempotency-Key')).toBe('key-1');
    expect(req.request.body).toEqual({ version: 2, expected_active_version: 1, reason: 'mejor examen', exception_reason: 'muestra chica' });
    req.flush({}, { status: 201, statusText: 'Created' });
  });

  it('reads the stored responses, completes them with the confirmed calls, and calibrates without a body', () => {
    service.responses().subscribe();
    http.expectOne(`${API}/policy/responses`).flush({ providers: [] });

    service.complete({ provider: 'omni-moderation', dataset: 'ALL', confirmed_calls: 7 }).subscribe();
    const complete = http.expectOne(`${API}/policy/responses/completions`);
    expect(complete.request.method).toBe('POST');
    expect(complete.request.body).toEqual({ provider: 'omni-moderation', dataset: 'ALL', confirmed_calls: 7 });
    complete.flush({ providers: [] }, { status: 202, statusText: 'Accepted' });

    service.calibrate().subscribe();
    const calibrate = http.expectOne(`${API}/policy/calibrations`);
    expect(calibrate.request.method).toBe('POST');
    expect(calibrate.request.body).toBeNull();
    calibrate.flush({ providers: [] });
  });

  it('previews a version by its number', () => {
    service.preview(3).subscribe();
    const req = http.expectOne(`${API}/policy/versions/3/preview`);
    expect(req.request.method).toBe('GET');
    req.flush({ version: 3, golden_version: 1, diff: [], exams: [], meets_target: false });
  });
});

describe('describeAdminProblem', () => {
  it('says there was no answer at all when the network fails (status 0)', () => {
    expect(describeAdminProblem({ status: 0 })).toContain('scripts/up.sh moderacion');
    expect(describeAdminProblem({})).toContain('No se pudo contactar');
  });

  it('explains 401 and 403 as a missing identity, not as a service bug', () => {
    for (const status of [401, 403]) expect(describeAdminProblem({ status, error: { detail: 'Requiere rol ADMIN' } })).toContain('identidad de ADMIN');
  });

  it('turns the contract error codes into messages an ADMIN can act on', () => {
    expect(describeAdminProblem({ status: 409, error: { error: 'active_version_changed' } })).toContain('cambió');
    expect(describeAdminProblem({ status: 409, error: { error: 'already_active' } })).toContain('ya es la que rige');
    expect(describeAdminProblem({ status: 409, error: { error: 'completion_in_progress' } })).toContain('Esperá');
    expect(describeAdminProblem({ status: 422, error: { error: 'exam_not_met' } })).toContain('motivo de excepción');
    expect(describeAdminProblem({ status: 422, error: { error: 'exam_missing' } })).toContain('no hay excepción');
    expect(describeAdminProblem({ status: 422, error: { error: 'nothing_to_complete' } })).toContain('nada que completar');
    expect(describeAdminProblem({ status: 422, error: { error: 'provider_not_enabled' } })).toContain('no está habilitado');
  });

  it('shows the new number when the calls missing changed, and the providers that lack answers', () => {
    expect(describeAdminProblem({ status: 409, error: { error: 'missing_calls_changed', missing_calls: 9 } })).toContain('ahora 9');
    expect(describeAdminProblem({ status: 409, error: { error: 'missing_calls_changed' } })).toContain('Volvé a mirarla');
    const text = describeAdminProblem({ status: 409, error: { error: 'responses_missing', missing: { 'omni-moderation': 3, 'llama-guard': 2 } } });
    expect(text).toContain('omni-moderation: 3');
    expect(text).toContain('llama-guard: 2');
    expect(describeAdminProblem({ status: 409, error: { error: 'responses_missing' } })).toContain('datos parciales');
  });

  it('falls back to the service detail for a code it does not know, so a new rule never looks blank', () => {
    expect(describeAdminProblem({ status: 422, error: { error: 'future_rule', detail: 'Una regla nueva' } })).toBe('Una regla nueva');
    expect(describeAdminProblem({ status: 400, error: { detail: 'candidate is required' } })).toBe('candidate is required');
  });

  it('keeps 5xx and bodies without JSON apart: a generic line with the status', () => {
    expect(describeAdminProblem({ status: 502, error: '<html>Bad Gateway</html>' })).toBe('El moderador respondió 502.');
    expect(describeAdminProblem({ status: 500, error: null })).toBe('El moderador respondió 500.');
  });
});
