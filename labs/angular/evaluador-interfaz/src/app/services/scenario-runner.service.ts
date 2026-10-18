import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import {
  AttemptClosedMessage,
  BridgeEventsResponse,
  HttpExchange,
  ParsedEvent,
  ScenarioCheck,
  ScenarioResult,
} from '../models/evaluador.models';
import {
  DIMENSIONS,
  LEARNER,
  SERVICE_PRODUCER,
  buildAttemptClosed,
  deferredOf,
  isoSeconds,
  notEvaluatedOf,
  parseEvent,
  payloadOf,
  scoresOf,
} from '../scenarios/attempt-closed';
import {
  INVALID_MODEL,
  RESTORE_STALE_MS,
  RESTORE_VERSION,
  RestoreMark,
  allMarks,
  clearMark,
  saveMark,
  tabId,
} from '../scenarios/restore-marks';
import { EvaluadorApiService } from './evaluador-api.service';

/** Lectura de llm.events para un texto buscado. */
export interface EventsRead {
  exchange: HttpExchange;
  list: ParsedEvent[];
  /** El puente leyó el tópico hasta el final: recién ahí «no aparece» prueba algo. */
  complete: boolean;
}

/** Resultado de esperar un evento. */
interface WaitResult {
  hit: ParsedEvent | null;
  last: EventsRead | null;
  ms: number;
}

/** Primer cierre válido, reutilizado por los escenarios que necesitan un intento ya evaluado. */
interface BaseAttempt {
  message: AttemptClosedMessage;
  published: HttpExchange;
  score: ParsedEvent | null;
  last: EventsRead | null;
  ms: number;
}

/** Tiempos de espera; se pueden acortar en las pruebas. */
export interface RunnerTimings {
  timeoutMs: number;
  everyMs: number;
}

const check = (label: string, ok: unknown): ScenarioCheck => ({ label, ok: !!ok });
const isStatus = (exchange: HttpExchange, status: number): ScenarioCheck =>
  check(
    `HTTP ${status}` + (exchange.status === status ? '' : ` (llegó ${exchange.status || 'sin respuesta'})`),
    exchange.status === status,
  );
const isComplete = (read: EventsRead): ScenarioCheck =>
  check(
    'lectura completa de llm.events' +
      (read.complete ? '' : ' (el puente cortó antes del final: el resultado no es concluyente)'),
    read.complete,
  );
const seconds = (ms: number): string => (ms / 1000).toFixed(1);

/**
 * Ejecuta los escenarios de la demo contra el broker local y compara con lo esperado. Es la
 * misma lógica que labs/html/evaluador-demo/index.html, separada de la presentación. Nunca reintenta
 * una operación por su cuenta: cada escenario se ejecuta una vez por pedido del usuario.
 */
@Injectable({ providedIn: 'root' })
export class ScenarioRunnerService {
  private readonly api = inject(EvaluadorApiService);
  private readonly tab = tabId();
  private base: BaseAttempt | null = null;
  timings: RunnerTimings = { timeoutMs: 45_000, everyMs: 1_500 };

  /** Olvida el intento base: «Correr todo» arranca de cero. */
  resetBase(): void {
    this.base = null;
  }

  /** Lee los mensajes de llm.events que mencionan el texto. */
  async eventsFor(query: string): Promise<EventsRead> {
    const exchange = await firstValueFrom(this.api.events(query));
    const body = exchange.body as BridgeEventsResponse | null;
    const events = body && Array.isArray(body.events) ? body.events : null;
    return {
      exchange,
      list: events ? events.map(parseEvent) : [],
      complete: !!events && body?.truncated === false,
    };
  }

  /** Publica un cierre de intento en el puente. */
  publish(message: AttemptClosedMessage, key?: string): Promise<HttpExchange> {
    return firstValueFrom(this.api.publish(message, key));
  }

  /** Ejecuta un escenario por id; un error inesperado se informa como comprobación fallida. */
  async run(id: string): Promise<ScenarioResult> {
    try {
      return await this.dispatch(id);
    } catch (error) {
      return { calls: [], checks: [check('error inesperado en la página: ' + String(error), false)] };
    }
  }

  /**
   * Al cargar: si una ejecución anterior de «Evaluador caído» quedó a medias, la deshace.
   * @returns el aviso para el usuario, o null si no había nada que deshacer
   */
  async recoverAssignment(): Promise<string | null> {
    const marks = allMarks().filter(m => m.tab === this.tab || Date.now() - (m.at || 0) > RESTORE_STALE_MS);
    if (!marks.length) {
      return null;
    }
    let restored = false;
    let failed = false;
    for (const mark of marks) {
      const result = await this.restoreAssignment(mark);
      restored = restored || result.restored;
      failed = failed || !result.done;
    }
    if (failed) {
      return 'Una ejecución anterior de «Evaluador caído» quedó a medias y no se pudo deshacer. Recargá la página con llm-service arriba para reintentarlo.';
    }
    return restored
      ? 'Una ejecución anterior de «Evaluador caído» quedó a medias: se restauró la asignación original del evaluador.'
      : 'Una ejecución anterior de «Evaluador caído» quedó a medias: la asignación del evaluador ya no era la temporal, así que no se tocó; solo se limpió lo que había quedado.';
  }

  private dispatch(id: string): Promise<ScenarioResult> {
    switch (id) {
      case 'valido':
        return this.validClose();
      case 'duplicado':
        return this.repeatedEvent();
      case 'mismo-intento':
        return this.sameAttemptNewEvent();
      case 'invalidos':
        return this.invalidEvents();
      case 'caido':
        return this.evaluatorDown();
      case 'chat-vacio':
        return this.emptyChat();
      case 'sin-ayuda':
        return this.onlyUnhelpedQuestions();
      case 'chat-mixto':
        return this.mixedChat();
      default:
        return Promise.resolve({ calls: [], checks: [check('escenario desconocido: ' + id, false)] });
    }
  }

  private async waitFor(query: string, predicate: (list: ParsedEvent[]) => ParsedEvent | undefined): Promise<WaitResult> {
    const started = Date.now();
    let last: EventsRead | null = null;
    do {
      last = await this.eventsFor(query);
      const hit = predicate(last.list);
      if (hit) {
        return { hit, last, ms: Date.now() - started };
      }
      await sleep(this.timings.everyMs);
    } while (Date.now() - started < this.timings.timeoutMs);
    return { hit: null, last, ms: Date.now() - started };
  }

  /** Publica tras `key` un intento testigo con la misma clave y espera su resultado. */
  private async witness(key: string): Promise<{ published: HttpExchange; read: EventsRead | null; check: ScenarioCheck }> {
    const message = buildAttemptClosed();
    const published = await this.publish(message, key);
    const wait =
      published.status === 200
        ? await this.waitFor(message.attemptId, l => scoresOf(l)[0] ?? deferredOf(l)[0])
        : { hit: null, last: null, ms: 0 };
    const waitSeconds = Math.round(this.timings.timeoutMs / 1000);
    return {
      published,
      read: wait.last,
      check: check(
        'el evaluador ya procesó lo publicado (testigo evaluado' +
          (wait.hit ? ` en ${seconds(wait.ms)} s)` : ` — no llegó en ${waitSeconds} s: el resultado no es concluyente)`),
        wait.hit,
      ),
    };
  }

  private async ensureBase(force = false): Promise<BaseAttempt> {
    if (this.base && !force) {
      return this.base;
    }
    const message = buildAttemptClosed();
    const published = await this.publish(message);
    const wait =
      published.status === 200
        ? await this.waitFor(message.attemptId, l => scoresOf(l)[0])
        : { hit: null, last: null, ms: 0 };
    this.base = { message, published, score: wait.hit, last: wait.last, ms: wait.ms };
    return this.base;
  }

  private async validClose(): Promise<ScenarioResult> {
    const base = await this.ensureBase(true);
    const score = base.score;
    const payload = payloadOf(score);
    const dims = (payload['dimensions'] as Record<string, number> | undefined) ?? {};
    const evaluator = payload['evaluator'] as { provider?: string } | undefined;
    const traceparent = score?.headers?.['traceparent'] ?? '';
    const total = payload['score'];
    return {
      calls: [base.published, base.last?.exchange].filter(isExchange),
      main: base.published,
      detail: score,
      checks: [
        isStatus(base.published, 200),
        check('llegó SCORE_CALCULATED' + (score ? ` (${seconds(base.ms)} s)` : ' a tiempo'), score),
        check('key = attemptId', score && score.key === base.message.attemptId),
        check(
          'eventVersion 1 y producer ' + SERVICE_PRODUCER,
          score && score.envelope?.eventVersion === 1 && score.envelope?.producer === SERVICE_PRODUCER,
        ),
        check(
          'las 5 dimensiones son enteros de 0 a 100',
          DIMENSIONS.every(d => Number.isInteger(dims[d]) && dims[d] >= 0 && dims[d] <= 100),
        ),
        check('puntaje total entero de 0 a 100', Number.isInteger(total) && (total as number) >= 0 && (total as number) <= 100),
        check('evaluador: proveedor fake', evaluator?.provider === 'fake'),
        check('lleva rubricVersionId', !!payload['rubricVersionId']),
        check(
          'mismo X-Request-Id que el cierre',
          score && score.headers['X-Request-Id'] === base.message.headers['X-Request-Id'],
        ),
        check(
          'traceparent hijo: mismo trace-id y parent-id nuevo',
          traceparent.split('-')[1] === base.message.traceId && traceparent.split('-')[2] !== base.message.parentId,
        ),
      ],
    };
  }

  private async repeatedEvent(): Promise<ScenarioResult> {
    const base = await this.ensureBase();
    if (!base.score) {
      return { calls: [base.published], checks: [check('el escenario 1 produjo un puntaje base', false)] };
    }
    const before = await this.eventsFor(base.message.attemptId);
    const again = await this.publish(base.message, base.message.attemptId);
    const witness = await this.witness(base.message.attemptId);
    const now = await this.eventsFor(base.message.attemptId);
    return this.noNewScore(before, again, witness, now);
  }

  private async sameAttemptNewEvent(): Promise<ScenarioResult> {
    const base = await this.ensureBase();
    if (!base.score) {
      return { calls: [base.published], checks: [check('el escenario 1 produjo un puntaje base', false)] };
    }
    const before = await this.eventsFor(base.message.attemptId);
    const published = await this.publish(buildAttemptClosed({ attemptId: base.message.attemptId }), base.message.attemptId);
    const witness = await this.witness(base.message.attemptId);
    const now = await this.eventsFor(base.message.attemptId);
    return this.noNewScore(before, published, witness, now);
  }

  private noNewScore(
    before: EventsRead,
    published: HttpExchange,
    witness: { published: HttpExchange; read: EventsRead | null; check: ScenarioCheck },
    now: EventsRead,
  ): ScenarioResult {
    const countBefore = scoresOf(before.list).length;
    const countAfter = scoresOf(now.list).length;
    return {
      calls: [before.exchange, published, witness.published, witness.read?.exchange, now.exchange].filter(isExchange),
      main: published,
      checks: [
        isStatus(published, 200),
        isComplete(before),
        witness.check,
        isComplete(now),
        check(`no aparece otro SCORE_CALCULATED (había ${countBefore}, hay ${countAfter})`, countAfter === countBefore),
      ],
    };
  }

  private async invalidEvents(): Promise<ScenarioResult> {
    const cohort = crypto.randomUUID();
    const variants = [
      buildAttemptClosed({ cohort, payload: { courseCohortId: cohort, learnerId: LEARNER, transcript: [] } }),
      buildAttemptClosed({ cohort, payload: { attemptId: 'abc', courseCohortId: cohort, learnerId: LEARNER, transcript: [] } }),
      buildAttemptClosed({
        cohort,
        payload: { attemptId: crypto.randomUUID(), courseCohortId: cohort, learnerId: LEARNER, transcript: 'hola' },
      }),
      buildAttemptClosed({ cohort, noTraceparent: true }),
      buildAttemptClosed({ cohort, noRequestId: true }),
      buildAttemptClosed({ cohort, noVersion: true }),
      buildAttemptClosed({ cohort, eventType: 'SOMETHING_ELSE' }),
    ];
    const calls: HttpExchange[] = [];
    // Misma clave Kafka para los inválidos y el testigo: comparten partición y se consumen en orden.
    for (const variant of variants) {
      calls.push(await this.publish(variant, cohort));
    }
    const witness = await this.witness(cohort);
    const read = await this.eventsFor(cohort);
    const published = calls.slice();
    calls.push(...[witness.published, witness.read?.exchange, read.exchange].filter(isExchange));
    const scores = read.list.filter(e => e.type.startsWith('SCORE_'));
    // Se coteja por eventId, no por cantidad.
    const sent = variants.map(v => v.eventId);
    const seen = new Set(read.list.map(e => e.envelope?.eventId));
    const found = sent.filter(id => seen.has(id)).length;
    const extra = read.list.filter(e => !e.type.startsWith('SCORE_') && !sent.includes(e.envelope?.eventId ?? '')).length;
    return {
      calls,
      main: calls[0],
      note: 'Esto prueba que ninguno produjo un puntaje, no dónde quedó cada uno: el dead-letter no tiene endpoint (ver Estado y pendientes).',
      checks: [
        check(`los ${variants.length} se publicaron (HTTP 200)`, published.every(c => c.status === 200)),
        check(
          `los ${variants.length} eventId publicados están en llm.events (hay ${found}` +
            (extra ? `, y ${extra} mensajes de más` : '') + ')',
          found === variants.length && extra === 0,
        ),
        witness.check,
        isComplete(read),
        check(`ningún SCORE_* (hay ${scores.length})`, scores.length === 0),
      ],
    };
  }

  private async evaluatorDown(): Promise<ScenarioResult> {
    const calls: HttpExchange[] = [];
    const push = (exchange: HttpExchange): HttpExchange => (calls.push(exchange), exchange);
    const current = push(await firstValueFrom(this.api.evaluatorAssignment()));
    const original = (current.body as { model_deployment_id?: string } | null)?.model_deployment_id;
    if (!original) {
      return { calls, checks: [check(`leer la asignación actual del evaluador (HTTP ${current.status})`, false)] };
    }
    const credentials = push(await firstValueFrom(this.api.providerCredentials()));
    const fake = ((credentials.body as { items?: { id: string; provider_key: string; state: string }[] } | null)?.items ?? [])
      .find(c => c.provider_key === 'fake' && c.state === 'ACTIVE');
    if (!fake) {
      return { calls, checks: [check('hay una credencial fake activa', false)] };
    }
    const candidates = push(await firstValueFrom(this.api.evaluatorModels()));
    const used = ((candidates.body as { items?: { candidate_slot: number | null }[] } | null)?.items ?? []).map(d => d.candidate_slot);
    const slot = [1, 2, 3].find(s => !used.includes(s));
    if (!slot) {
      return { calls, checks: [check('hay un slot de candidato libre (1–3)', false)] };
    }
    // La marca se anota ANTES de crear el deployment y se completa con su id apenas existe.
    const mark: RestoreMark = { v: RESTORE_VERSION, runId: crypto.randomUUID(), tab: this.tab, at: Date.now(), original, slot, depId: null };
    saveMark(mark);
    const created = push(await firstValueFrom(this.api.createDeployment(fake.id, INVALID_MODEL, slot)));
    const depId = (created.body as { id?: string } | null)?.id;
    if (!depId) {
      if (created.status) {
        clearMark(mark.runId);
      }
      return { calls, checks: [check(`crear el deployment ${INVALID_MODEL} (HTTP ${created.status || 'sin respuesta'})`, false)] };
    }
    mark.depId = depId;
    saveMark(mark);
    const message = buildAttemptClosed();
    let wait: WaitResult = { hit: null, last: null, ms: 0 };
    let published: HttpExchange | undefined;
    try {
      push(await firstValueFrom(this.api.assignEvaluator(depId)));
      published = push(await this.publish(message));
      if (published.status === 200) {
        wait = await this.waitFor(message.attemptId, l => deferredOf(l)[0] ?? scoresOf(l)[0]);
      }
    } finally {
      (await this.restoreAssignment(mark)).calls.forEach(push);
    }
    if (wait.last) {
      calls.push(wait.last.exchange);
    }
    const after = push(await firstValueFrom(this.api.evaluatorAssignment()));
    const deferred = wait.hit && wait.hit.type === 'SCORE_DEFERRED' ? wait.hit : null;
    const payload = payloadOf(deferred);
    return {
      calls,
      main: published,
      detail: deferred,
      checks: [
        published ? isStatus(published, 200) : check('publicar el cierre', false),
        check('llegó SCORE_DEFERRED (y no un puntaje)', deferred),
        check(`motivo INVALID_MODEL_RESPONSE (llegó ${payload['reason'] ?? '—'})`, payload['reason'] === 'INVALID_MODEL_RESPONSE'),
        check('trae retryFrom', !!payload['retryFrom']),
        check('mismo X-Request-Id que el cierre', deferred && deferred.headers['X-Request-Id'] === message.headers['X-Request-Id']),
        check(
          'asignación original restaurada',
          (after.body as { model_deployment_id?: string } | null)?.model_deployment_id === original,
        ),
      ],
    };
  }

  /**
   * Deshace una marca: devuelve la asignación original SOLO si el evaluador sigue apuntando al
   * deployment temporal (si alguien la cambió después, no se pisa) y archiva ese deployment.
   */
  private async restoreAssignment(mark: RestoreMark): Promise<{ calls: HttpExchange[]; done: boolean; restored: boolean }> {
    const calls: HttpExchange[] = [];
    let depId = mark.depId;
    if (!depId) {
      const candidates = await firstValueFrom(this.api.evaluatorModels());
      calls.push(candidates);
      if (candidates.status !== 200) {
        return { calls, done: false, restored: false };
      }
      const items = (candidates.body as { items?: { id: string; model_id: string; candidate_slot: number | null }[] } | null)?.items ?? [];
      depId = items.find(d => d.candidate_slot === mark.slot && d.model_id === INVALID_MODEL)?.id ?? null;
      if (!depId) {
        clearMark(mark.runId);
        return { calls, done: true, restored: false };
      }
    }
    const current = await firstValueFrom(this.api.evaluatorAssignment());
    calls.push(current);
    if (current.status !== 200) {
      return { calls, done: false, restored: false };
    }
    let restored = false;
    if ((current.body as { model_deployment_id?: string } | null)?.model_deployment_id === depId) {
      const put = await firstValueFrom(this.api.assignEvaluator(mark.original));
      calls.push(put);
      if (put.status !== 200) {
        return { calls, done: false, restored: false };
      }
      restored = true;
    }
    calls.push(await firstValueFrom(this.api.archiveEvaluatorModel(depId)));
    clearMark(mark.runId);
    return { calls, done: true, restored };
  }

  private async emptyChat(): Promise<ScenarioResult> {
    return this.notEvaluated(buildAttemptClosed({ transcript: [] }), 'NO_CHAT', true);
  }

  private async onlyUnhelpedQuestions(): Promise<ScenarioResult> {
    const message = buildAttemptClosed({
      transcript: [
        { interactionId: crypto.randomUUID(), position: 0, role: 'student', content: '¿Me ayudás con la recursión?', at: isoSeconds(), outcome: 'unavailable' },
        { interactionId: crypto.randomUUID(), position: 1, role: 'student', content: '¿Hay alguien ahí?', at: isoSeconds(), outcome: 'unavailable' },
      ],
    });
    return this.notEvaluated(message, 'NO_USABLE_TUTOR_RESPONSE', false);
  }

  private async notEvaluated(message: AttemptClosedMessage, reason: string, full: boolean): Promise<ScenarioResult> {
    const published = await this.publish(message, message.attemptId);
    const wait =
      published.status === 200
        ? await this.waitFor(message.attemptId, l => notEvaluatedOf(l)[0] ?? scoresOf(l)[0])
        : { hit: null, last: null, ms: 0 };
    const event = wait.hit && wait.hit.type === 'SCORE_NOT_EVALUATED' ? wait.hit : null;
    const payload = payloadOf(event);
    const checks = [
      isStatus(published, 200),
      check('llegó SCORE_NOT_EVALUATED' + (event ? ` (${seconds(wait.ms)} s)` : ' a tiempo'), event),
      check(`motivo ${reason} (llegó ${payload['reason'] ?? '—'})`, payload['reason'] === reason),
    ];
    if (full) {
      checks.push(
        check('key = attemptId', event && event.key === message.attemptId),
        check('sin nota: no lleva score ni dimensions', event && payload['score'] === undefined && payload['dimensions'] === undefined),
      );
    }
    checks.push(check('no hay SCORE_CALCULATED del intento', scoresOf(wait.last?.list ?? []).length === 0));
    if (full) {
      checks.push(check('mismo X-Request-Id que el cierre', event && event.headers['X-Request-Id'] === message.headers['X-Request-Id']));
    }
    return { calls: [published, wait.last?.exchange].filter(isExchange), main: published, detail: event, checks };
  }

  private async mixedChat(): Promise<ScenarioResult> {
    const message = buildAttemptClosed({
      transcript: [
        { position: 0, role: 'student', content: 'No entiendo por qué mi recursión no corta', outcome: 'completed' },
        { position: 1, role: 'tutor', content: '¿Qué pasa con n en cada llamada?', outcome: 'completed' },
        { position: 2, role: 'student', content: '¿Y si el caso base falla?', outcome: 'unavailable' },
      ],
    });
    const published = await this.publish(message, message.attemptId);
    const wait =
      published.status === 200
        ? await this.waitFor(message.attemptId, l => scoresOf(l)[0] ?? notEvaluatedOf(l)[0])
        : { hit: null, last: null, ms: 0 };
    const score = wait.hit && wait.hit.type === 'SCORE_CALCULATED' ? wait.hit : null;
    return {
      calls: [published, wait.last?.exchange].filter(isExchange),
      main: published,
      detail: score,
      checks: [
        isStatus(published, 200),
        check('llegó SCORE_CALCULATED' + (score ? ` (${seconds(wait.ms)} s)` : ' a tiempo'), score),
        check('no hay SCORE_NOT_EVALUATED del intento', notEvaluatedOf(wait.last?.list ?? []).length === 0),
      ],
    };
  }
}

function isExchange(value: HttpExchange | undefined | null): value is HttpExchange {
  return !!value;
}

function sleep(ms: number): Promise<void> {
  return new Promise(resolve => setTimeout(resolve, ms));
}
