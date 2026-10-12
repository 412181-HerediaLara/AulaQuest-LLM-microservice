import { DecisionResponse } from './moderation-api.service';

/** The student whose message is judged and the course the console plays (contract 3.0.0: `sender_id` is required). */
export const DEMO_SENDER_ID = 'alumno-a';
export const DEMO_COURSE_COHORT_ID = 'cohorte-demo';

/** Which providers must be down before the case is sent. */
export type OutagePreset = 'none' | 'omni-moderation' | 'all';

export interface ModerationCase {
  id: number;
  title: string;
  candidate: string;
  /** Previous messages (-2, -1); the console fills the form with them. */
  context: { position: -2 | -1; text: string }[];
  /** Case 1 is not a candidate: chat never sends it to llm-service. */
  sent: boolean;
  /** Case 5 repeats case 3's `idempotency_key` (network retry). */
  retryOfCase?: number;
  outage: OutagePreset;
  expected: { decision: DecisionResponse['decision'] | null; severity: DecisionResponse['severity']; provider?: string; note: string };
}

/** EP-08 definition §2.3 — the seven example messages, end to end (CA2). */
export const MODERATION_CASES: readonly ModerationCase[] = [
  {
    id: 1, title: 'Mensaje normal', candidate: '¿alguien tiene el apunte de álgebra?', context: [], sent: false, outage: 'none',
    expected: { decision: null, severity: null, note: 'No es candidato: el chat lo publica al instante y nunca llega al moderador.' },
  },
  {
    id: 2, title: '"Boludo" amistoso', candidate: 'che boludo, ¡aprobé!', context: [{ position: -1, text: '¿cómo te fue en el parcial?' }], sent: true, outage: 'none',
    expected: { decision: 'ALLOW', severity: 'LOW', note: 'Se publica. La decisión se guarda sin el texto.' },
  },
  {
    id: 3, title: 'Insulto en una discusión', candidate: 'sos un pelotudo', context: [{ position: -1, text: 'dejá de molestar' }], sent: true, outage: 'none',
    expected: { decision: 'BLOCK', severity: 'MEDIUM', note: 'Bloqueado. El alumno puede apelar en el chat.' },
  },
  {
    id: 4, title: 'Amenaza velada', candidate: 'sé dónde vivís, cuidate a la salida', context: [], sent: true, outage: 'none',
    expected: { decision: 'BLOCK', severity: 'HIGH', note: 'Bloqueado y notificaciones avisa al docente.' },
  },
  {
    id: 5, title: 'Reintento de red del caso 3', candidate: 'sos un pelotudo', context: [{ position: -1, text: 'dejá de molestar' }], sent: true, retryOfCase: 3, outage: 'none',
    expected: { decision: 'BLOCK', severity: 'MEDIUM', note: 'Misma clave que el caso 3: devuelve la decisión guardada y no llama a ningún proveedor (el contador no sube).' },
  },
  {
    id: 6, title: 'omni caído', candidate: 'sos un pelotudo', context: [{ position: -1, text: 'dejá de molestar' }], sent: true, outage: 'omni-moderation',
    expected: { decision: 'BLOCK', severity: 'MEDIUM', provider: 'llama-guard', note: 'omni no responde, el Round Robin salta a Llama Guard.' },
  },
  {
    id: 7, title: 'Todos los proveedores caídos', candidate: 'sos un pelotudo', context: [{ position: -1, text: 'dejá de molestar' }], sent: true, outage: 'all',
    expected: { decision: 'PENDING', severity: null, note: 'Queda retenido en la cola. Levantá los proveedores y mirá el historial: pasa a BLOCK MEDIUM.' },
  },
];

/** True when the verdict is the one the definition expects for the case. */
export function matchesExpected(testCase: ModerationCase, response: DecisionResponse): boolean {
  const expected = testCase.expected;
  return response.decision === expected.decision
    && response.severity === expected.severity
    && (!expected.provider || response.classifier_used === expected.provider);
}
