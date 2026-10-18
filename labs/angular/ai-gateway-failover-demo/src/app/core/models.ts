export type CandidateStatus = 'IDLE' | 'RUNNING' | 'SUCCESS' | 'FAILED' | 'SKIPPED' | 'TIMEOUT' | 'RECOVERING';
export type FakeMode = 'success' | 'http' | 'delay' | 'failThenSuccess';

export interface GatewayCall { at: string; function: string; provider: string; model: string; latency_ms: number; outcome: string; attempts: number; }
export interface DemoFailure { title: string; detail: string; retry: 'initialize' | 'run' | 'health'; }
export interface Credential { id?: string; provider_key?: string; providerKey?: string; display_name?: string; state?: string; identity?: { id: string }; }
export interface Deployment { id: string; credential_id?: string; credentialId?: string; provider_key?: string; providerKey?: string; model_id?: string; modelId?: string; }
export interface CandidateView { key: 'demo-a' | 'demo-b' | 'demo-c'; label: 'A' | 'B' | 'C'; status: CandidateStatus; latencyMs?: number; outcome?: string; detail?: string; }
export interface TimelineEntry { provider: string; status: CandidateStatus; outcome: string; latencyMs?: number; }
export interface FakeProgram { mode: FakeMode; status?: number; delayMs?: number; failures?: number; }
export interface Scenario { id: string; label: string; description: string; programs: Record<string, FakeProgram>; primeFailures?: number; recovery?: boolean; evaluator?: boolean; }
