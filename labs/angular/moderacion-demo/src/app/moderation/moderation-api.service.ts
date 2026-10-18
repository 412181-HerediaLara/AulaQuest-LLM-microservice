import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

/**
 * EP-08 / MOD-H07 — the console plays chat: it only talks to llm-service's moderation routes through the
 * Gateway (`/api/llm/moderation/**`), never to notifications or any other service (CA6).
 */
export const MODERATION_API = '/api/llm/moderation';

/** `position` ∈ {-2, -1, +1} (contract 3.0.0); `+1` is optional. */
export interface ContextMessage { position: -2 | -1 | 1; sender_id: string; text: string; }

/** Contract 3.0.0: `sender_id` is required; `course_cohort_id` is optional. */
export interface DecisionRequest {
  idempotency_key: string;
  sender_id: string;
  course_cohort_id?: string;
  candidate: string;
  context: ContextMessage[];
}

/** Severity on the wire (contract 3.0.0). */
export type Severity = 'LOW' | 'MEDIUM' | 'HIGH';

/** 200 of `POST /moderation/v1/decisions`; `severity` and `classifier_used` are null on `PENDING`, `category` only on `BLOCK`. */
export interface DecisionResponse {
  decision: 'ALLOW' | 'BLOCK' | 'PENDING';
  severity: Severity | null;
  category: string | null;
  decision_id: string | null;
  classifier_used: string | null;
  latency_ms: number;
}

/**
 * One provider of the panel. `position` is its place in the routing order (1 is first, 0 = not listed) and
 * `timeout_ms` its own timeout (null = the general one). Both come from llm-service's real configuration.
 */
export interface ProviderState {
  provider: string;
  down: boolean;
  calls: number;
  breaker: string;
  position: number;
  timeout_ms: number | null;
}
export interface ConsoleState { queue_pending: number; routing_mode: 'PRIORITY' | 'ROUND_ROBIN'; providers: ProviderState[]; }

/** One stored decision, never the student's text (CA5). */
export interface DecisionRow {
  id: string;
  idempotency_key: string;
  decision: 'ALLOW' | 'BLOCK' | 'PENDING';
  severity: Severity | null;
  category: string | null;
  classifier_used: string;
  latency_ms: number;
  supersedes_id: string | null;
  created_at: string;
}

@Injectable({ providedIn: 'root' })
export class ModerationApiService {
  private readonly http = inject(HttpClient);

  decide(request: DecisionRequest): Observable<DecisionResponse> {
    return this.http.post<DecisionResponse>(`${MODERATION_API}/v1/decisions`, request);
  }

  /** `provider` absent = every provider (definition §2.3, case 7). */
  setOutage(enabled: boolean, provider?: string): Observable<ConsoleState> {
    return this.http.put<ConsoleState>(`${MODERATION_API}/demo/outage`, provider ? { enabled, provider } : { enabled });
  }
}
