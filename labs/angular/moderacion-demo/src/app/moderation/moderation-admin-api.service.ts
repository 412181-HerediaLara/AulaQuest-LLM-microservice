import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { Severity } from './moderation-api.service';

/**
 * EP-08 / MOD-H13b — the console edits the corpus and the policy through llm-service's admin routes (contract
 * 3.8.0, scope `llm.moderation-corpus.manage`). The browser never sends an identity: the Gateway adds it. Nothing
 * here decides anything; every rule (protected categories, golden overlap, exam target) lives in the service.
 */
export const MODERATION_ADMIN_API = '/api/llm/admin/moderation';

export type Dataset = 'CALIBRATION' | 'GOLDEN';

/** Context message of a case: `position` ∈ {-2, -1, +1}; the text is the corpus text, never a student's. */
export interface CorpusContextMessage { position: -2 | -1 | 1; sender_id: string; text: string; }

export interface CorpusCase {
  id: string;
  /** `c-001`, `g-001`…: new cases are numbered by the server. */
  case_ref: string;
  dataset: Dataset;
  candidate: string;
  context: CorpusContextMessage[];
  category: string;
  expected_severity: Severity;
  /** true if and only if `expected_severity` is not `LOW`. */
  expected_block: boolean;
  doubtful: boolean;
  notes?: string;
  /** Second annotator's label; read only. */
  second_annotation?: Severity;
}

export interface CorpusCaseFilter { dataset?: Dataset; category?: string; severity?: Severity; page?: number; size?: number; }
export interface CorpusCasePage { items: CorpusCase[]; page: number; size: number; total: number; corpus_version: number; }

/** Body of `POST /corpus/cases` and `POST /golden/cases`; `reason` is always required. */
export interface CorpusCaseInput {
  candidate: string;
  context?: CorpusContextMessage[];
  category: string;
  expected_severity: Severity;
  expected_block: boolean;
  doubtful?: boolean;
  notes?: string;
  reason: string;
}

/** Body of `PATCH /corpus/cases/{id}`: only what changes, plus the reason. */
export interface CorpusCasePatch extends Partial<Omit<CorpusCaseInput, 'reason'>> { reason: string; }

export interface CorpusCaseWritten { case: CorpusCase; corpus_version: number; }
export interface GoldenCaseWritten { case: CorpusCase; golden_version: number; corpus_version: number; }

export interface CorpusSuggestions {
  cases: { id: string; case_ref: string; dataset: Dataset; category: string; snippet: string }[];
  categories: string[];
}

export interface CorpusCategory {
  category: string;
  severity: Severity;
  protected: boolean;
  calibration_cases: number;
  golden_cases: number;
}

export interface GoldenVersion {
  version: number;
  labels_hash: string;
  parent_version?: number;
  reason: string;
  actor?: string;
  case_count: number;
  created_at: string;
  changes: { case_ref: string; kind: 'ADDED' | 'REMOVED' | 'RELABELED'; from?: Severity; to?: Severity }[];
}

export interface Thresholds { media: number; alta: number; }

export interface PolicyVersionInput {
  thresholds: Record<string, Thresholds>;
  provider_categories: Record<string, Record<string, Severity>>;
  category_map: Record<string, string>;
  reason: string;
}

export interface PolicyVersion {
  version: number;
  policy_hash: string;
  corpus_policy: Record<string, Severity>;
  thresholds: Record<string, Partial<Thresholds>>;
  provider_categories: Record<string, Record<string, Severity>>;
  category_map: Record<string, string>;
  golden_version: number;
  parent_version?: number;
  reason: string;
  actor: string;
  created_at: string;
}

/** `active_version` is absent when the `application.yml` is the policy in force. */
export interface PolicyVersions { active_version?: number; items: PolicyVersion[]; }

export interface PolicyActivationInput {
  version: number;
  /** The version the ADMIN saw in force; absent if the `application.yml` rules. */
  expected_active_version?: number;
  reason: string;
  /** Reason of the exception when the exam did not reach the target. */
  exception_reason?: string;
}

export interface PolicyActivation {
  id: number;
  policy_version: number;
  previous_version?: number;
  action: 'ACTIVATE' | 'ROLLBACK';
  actor: string;
  reason: string;
  exception_reason?: string;
  created_at: string;
}

export interface CompletionInput {
  provider: string;
  dataset: Dataset | 'ALL';
  /** The calls the ADMIN saw missing in `GET /responses`; the service refuses (409) if that changed. */
  confirmed_calls: number;
}

export interface ProviderResponsesStatus {
  provider: string;
  model: string;
  stored: number;
  missing_calls: number;
  missing_by_dataset: { CALIBRATION?: number; GOLDEN?: number };
  oldest_response_at?: string;
  calls_per_minute?: number;
  estimated_minutes?: number;
  running: boolean;
  stopped_reason?: 'RATE_LIMITED' | 'PROVIDER_DOWN';
}
export interface PolicyResponses { providers: ProviderResponsesStatus[]; }

export interface ProviderCalibration {
  provider: string;
  decides_by: 'SCORE' | 'CATEGORY';
  thresholds: Partial<Thresholds>;
  provider_categories?: Record<string, Severity>;
  tally: { blocked: number; blocking: number; false_positives: number };
  matches_active: boolean;
}
export interface PolicyCalibration { providers: ProviderCalibration[]; }

export interface PolicyPreview {
  version: number;
  golden_version: number;
  active_version?: number;
  diff: { kind: 'THRESHOLD' | 'PROVIDER_CATEGORY' | 'CORPUS_CATEGORY'; key: string; from?: string; to?: string }[];
  exams: {
    provider: string;
    decides: boolean;
    cases: number;
    blocking: number;
    blocked: number;
    severity_hits: number;
    /** `case_ref` of the LOW cases that were blocked: never text. */
    false_positives: string[];
    /** `case_ref` of the cases to block that were not blocked. */
    missed_blocks: string[];
  }[];
  meets_target: boolean;
}

@Injectable({ providedIn: 'root' })
export class ModerationAdminApiService {
  private readonly http = inject(HttpClient);

  // ---- Corpus (MOD-H09) ----

  listCases(filter: CorpusCaseFilter = {}): Observable<CorpusCasePage> {
    return this.http.get<CorpusCasePage>(`${MODERATION_ADMIN_API}/corpus/cases`, { params: queryOf({ ...filter }) });
  }

  createCase(input: CorpusCaseInput): Observable<CorpusCaseWritten> {
    return this.http.post<CorpusCaseWritten>(`${MODERATION_ADMIN_API}/corpus/cases`, input);
  }

  updateCase(id: string, patch: CorpusCasePatch): Observable<CorpusCaseWritten> {
    return this.http.patch<CorpusCaseWritten>(`${MODERATION_ADMIN_API}/corpus/cases/${id}`, patch);
  }

  /** DELETE carries the reason in its body, as the contract defines. */
  deleteCase(id: string, reason: string): Observable<CorpusCaseWritten> {
    return this.http.delete<CorpusCaseWritten>(`${MODERATION_ADMIN_API}/corpus/cases/${id}`, { body: { reason } });
  }

  /** The service wants 2 to 200 characters; it answers up to 10 cases and 10 categories. */
  suggest(q: string): Observable<CorpusSuggestions> {
    return this.http.get<CorpusSuggestions>(`${MODERATION_ADMIN_API}/corpus/suggestions`, { params: queryOf({ q }) });
  }

  categories(): Observable<{ items: CorpusCategory[] }> {
    return this.http.get<{ items: CorpusCategory[] }>(`${MODERATION_ADMIN_API}/corpus/categories`);
  }

  /** One JSON line per case (`application/x-ndjson`), returned as text. */
  exportDataset(dataset: Dataset): Observable<string> {
    return this.http.get(`${MODERATION_ADMIN_API}/corpus/export`, { params: queryOf({ dataset }), responseType: 'text' });
  }

  // ---- Golden (MOD-H12) ----

  goldenVersions(): Observable<{ items: GoldenVersion[] }> {
    return this.http.get<{ items: GoldenVersion[] }>(`${MODERATION_ADMIN_API}/golden/versions`);
  }

  createGoldenCase(input: CorpusCaseInput): Observable<GoldenCaseWritten> {
    return this.http.post<GoldenCaseWritten>(`${MODERATION_ADMIN_API}/golden/cases`, input);
  }

  // ---- Policy (MOD-H10a / MOD-H10b) ----

  policyVersions(): Observable<PolicyVersions> {
    return this.http.get<PolicyVersions>(`${MODERATION_ADMIN_API}/policy/versions`);
  }

  createPolicyVersion(input: PolicyVersionInput): Observable<PolicyVersion> {
    return this.http.post<PolicyVersion>(`${MODERATION_ADMIN_API}/policy/versions`, input);
  }

  activations(): Observable<{ items: PolicyActivation[] }> {
    return this.http.get<{ items: PolicyActivation[] }>(`${MODERATION_ADMIN_API}/policy/activations`);
  }

  /** `Idempotency-Key` is required: the same key with the same version returns the activation already made. */
  activate(input: PolicyActivationInput, idempotencyKey: string): Observable<PolicyActivation> {
    return this.http.post<PolicyActivation>(`${MODERATION_ADMIN_API}/policy/activations`, input, {
      headers: { 'Idempotency-Key': idempotencyKey },
    });
  }

  responses(): Observable<PolicyResponses> {
    return this.http.get<PolicyResponses>(`${MODERATION_ADMIN_API}/policy/responses`);
  }

  /** 202: runs in the background. Never call it without the ADMIN having confirmed the calls she saw. */
  complete(input: CompletionInput): Observable<PolicyResponses> {
    return this.http.post<PolicyResponses>(`${MODERATION_ADMIN_API}/policy/responses/completions`, input);
  }

  /** Calibrates with the stored responses of the calibration set; it calls no provider and saves nothing. */
  calibrate(): Observable<PolicyCalibration> {
    return this.http.post<PolicyCalibration>(`${MODERATION_ADMIN_API}/policy/calibrations`, null);
  }

  preview(version: number): Observable<PolicyPreview> {
    return this.http.get<PolicyPreview>(`${MODERATION_ADMIN_API}/policy/versions/${version}/preview`);
  }
}

/** Drops absent filters so the URL carries only what the ADMIN chose. */
function queryOf(values: Record<string, string | number | undefined>): HttpParams {
  let params = new HttpParams();
  for (const [key, value] of Object.entries(values)) {
    if (value !== undefined && value !== '') params = params.set(key, String(value));
  }
  return params;
}
