/**
 * Router de fixtures del modo `MOCK`.
 *
 * Matchea método HTTP + expresión regular de URL y despacha la fixture o el
 * `ProblemDetail` correspondiente de `fixtures.calibration.ts`. Es puro: no
 * conoce Angular ni `HttpClient`, sólo describe la respuesta para que
 * `mockBackendInterceptor` la materialice como `HttpResponse`/`HttpErrorResponse`.
 */

import type { CalibrationRun } from '../../features/calibration/models/calibration.models';
import {
  FIXTURE_ACTIVE_CALIBRATION,
  FIXTURE_ACTIVATION_PREVIEW,
  FIXTURE_CHALLENGE_ASSIGNMENTS,
  FIXTURE_COURSE_CHALLENGES,
  FIXTURE_CHALLENGE_OVERLAY,
  FIXTURE_METRICS_FAILED,
  FIXTURE_METRICS_PASSED,
  FIXTURE_PENDING_EVALUATIONS,
  FIXTURE_PROBLEM_409,
  FIXTURE_PROBLEM_422,
  FIXTURE_REBASE_RESULT,
  FIXTURE_RUN_FAILED,
  FIXTURE_RUN_PASSED,
  FIXTURE_RUN_QUEUED,
  FIXTURE_RUN_RUNNING,
  FIXTURE_RUN_ID,
  FIXTURE_RUN_FAILED_ID,
  FIXTURE_RUN_QUEUED_ID,
  FIXTURE_RUN_RUNNING_ID,
  FIXTURE_RUNS,
  FIXTURE_STABILITY_GROUPS,
  FIXTURE_STALE_PREVIEW_TOKEN
} from './fixtures.calibration';
import {
  MOCK_GOLDEN_SETS,
  MOCK_GOLDEN_SET_DETAIL,
  MOCK_ELIGIBLE_INTERACTIONS,
  MOCK_IMPORT_BATCH
} from './fixtures.golden-sets';
import {
  MOCK_RUBRICS,
  MOCK_RUBRIC_TEMPLATES,
  MOCK_RUBRIC_VERSION
} from './fixtures.rubrics';
import { MOCK_RUBRIC_PACK, MOCK_RUBRIC_PACKS } from './fixtures.rubric-packs';
import {
  MOCK_EVALUATOR_SKILLS,
  MOCK_SKILL_VERSION,
  MOCK_COURSE_ATTACHMENTS,
  MOCK_CONTEXT_ESTIMATE
} from './fixtures.skills';
import {
  MOCK_MODEL_DEPLOYMENTS,
  MOCK_NEW_DEPLOYMENT,
  MOCK_PROVIDER_CREDENTIAL,
  MOCK_SHADOW_RUNS
} from './fixtures.shadow-models';

/** Request mínima que el router necesita para decidir la respuesta. */
export interface MockRequest {
  readonly method: string;
  readonly url: string;
  readonly body?: unknown;
}

/** Respuesta canónica de una ruta mockeada. */
export interface MockRouteResponse {
  readonly status: number;
  readonly body?: unknown;
  readonly statusText?: string;
  readonly latencyMs?: number;
}

/** Respuesta de una ruta matcheada, con su identificador para diagnóstico. */
export interface MockRouteMatch extends MockRouteResponse {
  readonly route: string;
  readonly method: string;
  readonly url: string;
}

interface MockRoute {
  readonly id: string;
  readonly method: string;
  readonly pattern: RegExp;
  readonly respond: (request: MockRequest, params: readonly string[]) => MockRouteResponse | null;
}

/** Latencia por defecto de las respuestas mockeadas (0 = síncrona). */
export const DEFAULT_MOCK_LATENCY_MS = 0;

const JSON_HEADERS: Readonly<Record<string, string>> = Object.freeze({
  'Content-Type': 'application/json'
});

function itemsPage(items: unknown): { readonly items: unknown } {
  return { items };
}

function notFoundProblem(runId: string): MockRouteResponse {
  return {
    status: 404,
    body: {
      status: 404,
      code: 'CALIBRATION_NOT_FOUND',
      detail: `No se encontró la corrida de calibración ${runId}.`,
      requestId: 'req-fixture-404'
    }
  };
}

/** Contadores deterministas para simular progreso de corridas. */
const progressiveTicks = new Map<string, number>();
const INITIAL_MOCK_BUDGET_POLICIES: readonly Record<string, unknown>[] = [
  {
    policyId: '00000000-0000-4000-8000-000000000104',
    functionKey: 'EVALUATOR',
    periodKind: 'UTC_DAY',
    maxCalls: 1000,
    maxTokens: 2000000,
    maxCostUsd: 20,
    effectiveFrom: '2026-10-01T00:00:00Z',
    effectiveTo: null,
    changedByUserId: '00000000-0000-4000-8000-000000000001',
    reason: 'Límite inicial de evaluación'
  },
  {
    policyId: '00000000-0000-4000-8000-000000000105',
    functionKey: 'TUTOR',
    periodKind: 'UTC_DAY',
    maxCalls: 2000,
    maxTokens: 750000,
    maxCostUsd: 40,
    effectiveFrom: '2026-10-01T00:00:00Z',
    effectiveTo: null,
    changedByUserId: '00000000-0000-4000-8000-000000000001',
    reason: 'Límite inicial de tutoría'
  }
];
const MOCK_BUDGET_POLICIES: Array<Record<string, unknown>> = INITIAL_MOCK_BUDGET_POLICIES.map((policy) => ({ ...policy }));
let mockBudgetPolicySequence = 106;

/** Reinicia el estado interno del router (contadores de progreso). */
export function resetMockRouterState(): void {
  progressiveTicks.clear();
  MOCK_BUDGET_POLICIES.splice(
    0,
    MOCK_BUDGET_POLICIES.length,
    ...INITIAL_MOCK_BUDGET_POLICIES.map((policy) => ({ ...policy }))
  );
  mockBudgetPolicySequence = 106;
}

function progressiveState(runId: string): CalibrationRun {
  const tick = progressiveTicks.get(runId) ?? 0;
  progressiveTicks.set(runId, tick + 1);
  if (tick <= 0) {
    return FIXTURE_RUN_QUEUED;
  }
  if (tick === 1) {
    return FIXTURE_RUN_RUNNING;
  }
  return FIXTURE_RUN_PASSED;
}

function findRun(runId: string): CalibrationRun | null {
  if (runId === FIXTURE_RUN_ID) {
    return FIXTURE_RUN_PASSED;
  }
  if (runId === FIXTURE_RUN_FAILED_ID) {
    return FIXTURE_RUN_FAILED;
  }
  if (runId === FIXTURE_RUN_RUNNING_ID) {
    return FIXTURE_RUN_RUNNING;
  }
  if (runId === FIXTURE_RUN_QUEUED_ID) {
    return progressiveState(runId);
  }
  return null;
}

function readStringField(body: unknown, key: string): string | undefined {
  if (body === null || typeof body !== 'object') {
    return undefined;
  }
  const value = (body as Record<string, unknown>)[key];
  return typeof value === 'string' ? value : undefined;
}

function hasField(body: unknown, key: string): boolean {
  if (body === null || typeof body !== 'object') {
    return false;
  }
  return (body as Record<string, unknown>)[key] !== undefined;
}

/** Lee `secrets.apiKey` del body de alta de credencial. */
function readApiKey(body: unknown): string | undefined {
  if (body === null || typeof body !== 'object') {
    return undefined;
  }
  return readStringField((body as Record<string, unknown>)['secrets'], 'apiKey');
}

function validationProblem(detail: string): MockRouteResponse {
  return {
    status: 422,
    body: {
      status: 422,
      code: 'VALIDATION_ERROR',
      detail,
      requestId: 'req-fixture-422'
    }
  };
}

/**
 * Tabla de rutas del modo Mock.
 *
 * El orden importa: las rutas específicas (`stability-groups`, `metrics`,
 * `activate`) se evalúan antes que el matcher genérico de `{runId}`.
 */
export const MOCK_ROUTES: readonly MockRoute[] = [
  {
    id: 'calibrations.list',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/calibrations$/,
    respond: () => ({
      status: 200,
      body: itemsPage(FIXTURE_RUNS),
      latencyMs: 20
    })
  },
  {
    id: 'calibrations.stability-groups',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/calibrations\/stability-groups$/,
    respond: () => ({
      status: 200,
      body: itemsPage(FIXTURE_STABILITY_GROUPS)
    })
  },
  {
    id: 'calibrations.start',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/calibrations$/,
    respond: (request): MockRouteResponse | null => {
      if (!hasField(request.body, 'rubricVersionId') || !hasField(request.body, 'goldenSetVersionId')) {
        return { status: 422, body: FIXTURE_PROBLEM_422 };
      }
      resetMockRouterState();
      return {
        status: 202,
        body: FIXTURE_RUN_QUEUED,
        latencyMs: 10
      };
    }
  },
  {
    id: 'calibrations.activate-preview',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/calibrations\/[^/]+\/activate-preview$/,
    respond: () => ({
      status: 200,
      body: FIXTURE_ACTIVATION_PREVIEW
    })
  },
  {
    id: 'calibrations.activate',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/calibrations\/[^/]+\/activate$/,
    respond: (request): MockRouteResponse => {
      const token = readStringField(request.body, 'previewToken');
      if (token === FIXTURE_STALE_PREVIEW_TOKEN) {
        return { status: 409, body: FIXTURE_PROBLEM_409 };
      }
      return { status: 200, body: FIXTURE_ACTIVE_CALIBRATION };
    }
  },
  {
    id: 'calibrations.metrics',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/calibrations\/([^/]+)\/metrics$/,
    respond: (_request, params): MockRouteResponse => {
      const runId = params[0] ?? '';
      const metrics = runId === FIXTURE_RUN_FAILED_ID ? FIXTURE_METRICS_FAILED : FIXTURE_METRICS_PASSED;
      return { status: 200, body: metrics, latencyMs: 10 };
    }
  },
  {
    id: 'calibrations.get',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/calibrations\/([^/]+)$/,
    respond: (_request, params): MockRouteResponse | null => {
      const runId = params[0] ?? '';
      const run = findRun(runId);
      return run === null ? notFoundProblem(runId) : { status: 200, body: run };
    }
  },
  {
    id: 'active-calibration.get',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/active-calibration$/,
    respond: () => ({
      status: 404,
      body: {
        status: 404,
        code: 'NOT_FOUND',
        detail: 'El curso no tiene una calibración activa.',
        requestId: 'req-fixture-active-404'
      }
    })
  },
  {
    id: 'challenges.list',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/challenges$/,
    respond: () => ({
      status: 200,
      body: itemsPage(FIXTURE_COURSE_CHALLENGES)
    })
  },
  {
    id: 'assignments.list',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/challenge-calibration-assignments$/,
    respond: () => ({
      status: 200,
      body: itemsPage(FIXTURE_CHALLENGE_ASSIGNMENTS)
    })
  },
  {
    id: 'pending-evaluations.list',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/pending-evaluations$/,
    respond: () => ({
      status: 200,
      body: itemsPage(FIXTURE_PENDING_EVALUATIONS)
    })
  },
  {
    id: 'challenge-calibrations.reviews',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/challenge-calibrations\/([^/]+)\/reviews$/,
    respond: () => ({ status: 200, body: FIXTURE_CHALLENGE_OVERLAY })
  },
  {
    id: 'challenge-calibrations.get',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/challenge-calibrations\/([^/]+)$/,
    respond: () => ({ status: 200, body: FIXTURE_CHALLENGE_OVERLAY })
  },
  {
    id: 'challenge-calibrations.draft',
    method: 'PUT',
    pattern: /\/courses\/[^/]+\/challenge-calibrations\/([^/]+)\/draft$/,
    respond: () => ({ status: 200, body: FIXTURE_CHALLENGE_OVERLAY })
  },
  {
    id: 'challenge-calibrations.rebase',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/challenge-calibrations\/([^/]+)\/rebase$/,
    respond: () => ({ status: 200, body: FIXTURE_REBASE_RESULT })
  },
  // --- Golden Sets ---
  {
    id: 'golden-sets.detailsBatch',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/golden-sets\/details:batch$/,
    respond: (request) => {
      const body = request.body as
        | { version_ids?: readonly string[]; versionIds?: readonly string[] }
        | undefined;
      const versionIds = body?.version_ids ?? body?.versionIds ?? [];
      return {
        status: 200,
        body: {
          items: versionIds.map((id) => ({ ...MOCK_GOLDEN_SET_DETAIL, id }))
        }
      };
    }
  },
  {
    id: 'golden-sets.list',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/golden-sets$/,
    respond: () => ({ status: 200, body: { items: MOCK_GOLDEN_SETS } })
  },
  {
    id: 'golden-sets.get',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/golden-sets\/([^/]+)$/,
    respond: () => ({ status: 200, body: MOCK_GOLDEN_SET_DETAIL })
  },
  {
    id: 'golden-sets.create',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/golden-sets$/,
    respond: () => ({ status: 201, body: MOCK_GOLDEN_SETS[0] })
  },
  {
    id: 'golden-sets.addCase',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/golden-sets\/[^/]+\/cases$/,
    respond: () => ({ status: 201, body: { id: 'c-new', order: 1, author: '11111111-1111-1111-1111-111111111111', reviewState: 'DRAFT' } })
  },
  {
    id: 'golden-sets.publish',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/golden-sets\/[^/]+\/publish$/,
    respond: () => ({ status: 200, body: null })
  },
  {
    id: 'golden-sets.interactions',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/eligible-interactions$/,
    respond: () => ({ status: 200, body: { items: MOCK_ELIGIBLE_INTERACTIONS } })
  },
  {
    id: 'golden-sets.import',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/golden-set-imports$/,
    respond: () => ({ status: 201, body: MOCK_IMPORT_BATCH })
  },
  {
    id: 'golden-sets.validateImport',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/golden-set-imports\/[^/]+\/validate$/,
    respond: () => ({ status: 200, body: MOCK_IMPORT_BATCH })
  },
  {
    id: 'golden-sets.commitImport',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/golden-set-imports\/[^/]+\/commit$/,
    respond: () => ({ status: 200, body: MOCK_IMPORT_BATCH })
  },
  // --- Rubrics ---
  {
    id: 'rubrics.list',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/rubrics$/,
    respond: () => ({ status: 200, body: { items: MOCK_RUBRICS } })
  },
  {
    id: 'rubrics.get',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/rubrics\/([^/]+)$/,
    respond: () => ({ status: 200, body: MOCK_RUBRIC_VERSION })
  },
  {
    id: 'rubrics.templates',
    method: 'GET',
    pattern: /\/rubric-templates$/,
    respond: () => ({ status: 200, body: MOCK_RUBRIC_TEMPLATES })
  },
  {
    id: 'rubrics.create',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/rubrics$/,
    respond: () => ({ status: 201, body: MOCK_RUBRIC_VERSION })
  },
  {
    id: 'rubrics.update',
    method: 'PATCH',
    pattern: /\/courses\/[^/]+\/rubrics\/([^/]+)$/,
    respond: () => ({ status: 200, body: MOCK_RUBRIC_VERSION })
  },
  {
    id: 'rubrics.publish',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/rubrics\/[^/]+\/publish$/,
    respond: () => ({ status: 200, body: null })
  },
  {
    id: 'rubrics.nextVersion',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/rubrics\/[^/]+\/next-version$/,
    respond: () => ({ status: 201, body: { ...MOCK_RUBRIC_VERSION, state: 'DRAFT', revision: 2 } })
  },
  // --- Rubric Packs ---
  {
    id: 'rubric-packs.list',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/rubric-packs$/,
    respond: () => ({ status: 200, body: { items: MOCK_RUBRIC_PACKS } })
  },
  {
    id: 'rubric-packs.get',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/rubric-packs\/[^/]+$/,
    respond: () => ({ status: 200, body: MOCK_RUBRIC_PACK })
  },
  {
    id: 'rubric-packs.create',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/rubric-packs$/,
    respond: () => ({ status: 201, body: MOCK_RUBRIC_PACK })
  },
  {
    id: 'rubric-packs.update',
    method: 'PATCH',
    pattern: /\/courses\/[^/]+\/rubric-packs\/[^/]+$/,
    respond: () => ({ status: 200, body: MOCK_RUBRIC_PACK })
  },
  {
    id: 'rubric-packs.publish',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/rubric-packs\/[^/]+\/publish$/,
    respond: () => ({ status: 200, body: { ...MOCK_RUBRIC_PACK, state: 'PUBLISHED' } })
  },
  {
    id: 'rubric-packs.derive-golden-set',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/rubric-packs\/[^/]+\/derive-golden-set$/,
    respond: () => ({ status: 201, body: MOCK_GOLDEN_SETS[0] })
  },
  {
    id: 'rubric-packs.next-version',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/rubric-packs\/[^/]+\/next-version$/,
    respond: () => ({ status: 201, body: { ...MOCK_RUBRIC_PACK, version: 2, revision: 2 } })
  },
  {
    id: 'rubric-packs.retire',
    method: 'DELETE',
    pattern: /\/courses\/[^/]+\/rubric-packs\/[^/]+$/,
    respond: () => ({ status: 204 })
  },
  // --- Skills ---
  {
    id: 'skills.catalog',
    method: 'GET',
    pattern: /^(?:\/api\/llm)?\/evaluator-skills$/,
    respond: () => ({ status: 200, body: MOCK_EVALUATOR_SKILLS })
  },
  {
    id: 'skills.versions',
    method: 'GET',
    pattern: /\/evaluator-skills\/[^/]+\/versions$/,
    respond: () => ({ status: 200, body: [MOCK_SKILL_VERSION] })
  },
  {
    id: 'skills.content',
    method: 'GET',
    pattern: /\/evaluator-skill-versions\/[^/]+\/content$/,
    respond: () => ({ status: 200, body: MOCK_SKILL_VERSION })
  },
  {
    id: 'skills.course',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/evaluator-skills$/,
    respond: () => ({ status: 200, body: MOCK_COURSE_ATTACHMENTS })
  },
  {
    id: 'skills.updateCourse',
    method: 'PUT',
    pattern: /\/courses\/[^/]+\/evaluator-skills$/,
    respond: () => ({ status: 200, body: null })
  },
  {
    id: 'skills.estimate',
    method: 'POST',
    pattern: /\/evaluator-skill-context\/estimate$/,
    respond: () => ({ status: 200, body: MOCK_CONTEXT_ESTIMATE })
  },
  // --- Shadow Models ---
  {
    id: 'shadow-models.list',
    method: 'GET',
    pattern: /\/admin\/evaluator-models$/,
    respond: () => ({ status: 200, body: MOCK_MODEL_DEPLOYMENTS })
  },
  {
    id: 'shadow-models.target',
    method: 'GET',
    pattern: /\/admin\/evaluator-models\/calibration-target$/,
    respond: () => ({ status: 200, body: MOCK_MODEL_DEPLOYMENTS[0] })
  },
  {
    id: 'shadow-models.selectTarget',
    method: 'POST',
    pattern: /\/admin\/evaluator-models\/[^/]+\/select-for-calibration$/,
    respond: () => ({ status: 200, body: MOCK_MODEL_DEPLOYMENTS[0] })
  },
  {
    id: 'shadow-models.assignment',
    method: 'GET',
    pattern: /\/model-assignments\/([^/]+)$/,
    respond: () => ({ status: 200, body: { modelDeploymentId: 'f98dfc2c-ebc4-499e-a3ce-7e74b9db6e47' } })
  },
  {
    id: 'shadow-models.setAssignment',
    method: 'PUT',
    pattern: /\/model-assignments\/([^/]+)$/,
    respond: () => ({ status: 200, body: { modelDeploymentId: 'f98dfc2c-ebc4-499e-a3ce-7e74b9db6e47' } })
  },
  {
    id: 'shadow-models.shadowRuns',
    method: 'GET',
    pattern: /\/courses\/[^/]+\/shadow-runs$/,
    respond: () => ({ status: 200, body: MOCK_SHADOW_RUNS })
  },
  {
    id: 'shadow-models.startShadowRun',
    method: 'POST',
    pattern: /\/courses\/[^/]+\/shadow-runs$/,
    respond: () => ({ status: 201, body: MOCK_SHADOW_RUNS[0] })
  },
  {
    id: 'provider-credentials.create',
    method: 'POST',
    pattern: /\/admin\/provider-credentials$/,
    respond: (request): MockRouteResponse => {
      const providerKey = readStringField(request.body, 'providerKey');
      const displayName = readStringField(request.body, 'displayName');
      const apiKey = readApiKey(request.body);
      if (!providerKey || !displayName || !apiKey) {
        return validationProblem(
          'providerKey, displayName y secrets.apiKey son obligatorios.'
        );
      }
      return {
        status: 201,
        body: {
          ...MOCK_PROVIDER_CREDENTIAL,
          providerKey,
          displayName,
          mask: `••••${apiKey.slice(-4)}`
        }
      };
    }
  },
  {
    id: 'gateway.budget-policies.list',
    method: 'GET',
    pattern: /\/admin\/gateway\/budget-policies$/,
    respond: () => ({ status: 200, body: [...MOCK_BUDGET_POLICIES] })
  },
  {
    id: 'gateway.budget-policies.update',
    method: 'PUT',
    pattern: /\/admin\/gateway\/budget-policies\/([^/]+)$/,
    respond: (request, params): MockRouteResponse => {
      const functionKey = params[0] ?? '';
      if (functionKey !== 'EVALUATOR' && functionKey !== 'TUTOR') {
        return { status: 422, body: { status: 422, code: 'UNSUPPORTED_FUNCTION', detail: 'Solo se admiten EVALUATOR y TUTOR.', requestId: 'req-fixture-422' } };
      }
      const reason = readStringField(request.body, 'reason')?.trim() ?? '';
      if (reason.length < 1 || reason.length > 500) {
        return { status: 400, body: { status: 400, code: 'INVALID_REASON', detail: 'El motivo debe tener entre 1 y 500 caracteres.', requestId: 'req-fixture-400' } };
      }
      const body = request.body as Record<string, unknown>;
      const maxCalls = body['maxCalls'];
      const maxTokens = body['maxTokens'];
      const maxCostUsd = body['maxCostUsd'];
      if (!Number.isSafeInteger(maxCalls) || (maxCalls as number) < 0 || !Number.isSafeInteger(maxTokens) || (maxTokens as number) < 0 || typeof maxCostUsd !== 'number' || !Number.isFinite(maxCostUsd) || maxCostUsd < 0 || Math.round(maxCostUsd * 1_000_000) !== maxCostUsd * 1_000_000) {
        return validationProblem('Los límites deben ser números no negativos; el costo admite hasta 6 decimales.');
      }
      const timestamp = new Date().toISOString();
      const active = MOCK_BUDGET_POLICIES.find((policy) => policy['functionKey'] === functionKey && policy['effectiveTo'] === null);
      if (active) active['effectiveTo'] = timestamp;
      const policyId = `00000000-0000-4000-8000-${String(mockBudgetPolicySequence++).padStart(12, '0')}`;
      const policy = {
        policyId,
        functionKey,
        periodKind: 'UTC_DAY',
        maxCalls,
        maxTokens,
        maxCostUsd,
        effectiveFrom: timestamp,
        effectiveTo: null,
        changedByUserId: '00000000-0000-4000-8000-000000000001',
        reason
      };
      MOCK_BUDGET_POLICIES.push(policy);
      return { status: 200, body: policy };
    }
  },
  {
    id: 'provider-credentials.deploy',
    method: 'POST',
    pattern: /\/admin\/provider-credentials\/([^/]+)\/deployments$/,
    respond: (request, params): MockRouteResponse => {
      const modelId = readStringField(request.body, 'modelId');
      if (!modelId) {
        return validationProblem('modelId es obligatorio.');
      }
      return {
        status: 201,
        body: {
          ...MOCK_NEW_DEPLOYMENT,
          credentialId: params[0] ?? MOCK_NEW_DEPLOYMENT.credentialId,
          modelId
        }
      };
    }
  }
];

/**
 * Busca la primera ruta que matchea método + URL y devuelve su respuesta.
 * Ignora query string y fragmento al aplicar la expresión regular.
 */
export function matchMockRoute(request: MockRequest): MockRouteMatch | null {
  const method = request.method.toUpperCase();
  const path = request.url.split('?')[0]?.split('#')[0] ?? request.url;

  for (const route of MOCK_ROUTES) {
    if (route.method !== method) {
      continue;
    }
    const match = route.pattern.exec(path);
    if (match === null) {
      continue;
    }
    const params = match.slice(1);
    const response = route.respond(request, params);
    if (response === null) {
      continue;
    }
    return {
      ...response,
      latencyMs: response.latencyMs ?? DEFAULT_MOCK_LATENCY_MS,
      route: route.id,
      method,
      url: request.url
    };
  }
  return null;
}

/** Cabeceras JSON que `mockBackendInterceptor` adjunta a las respuestas. */
export function mockResponseHeaders(): Readonly<Record<string, string>> {
  return JSON_HEADERS;
}
