import type {
  RubricSummary,
  RubricTemplateSummary,
  RubricVersion
} from '../../features/rubrics/models/rubric.models';

export const MOCK_RUBRIC_TEMPLATES: readonly RubricTemplateSummary[] = [
  {
    id: '10000000-0000-0000-0000-000000000002',
    name: 'Plantilla Base Institucional',
    description: 'Rúbrica base institucional con 5 dimensiones pedagógicas equilibradas.'
  }
];

export const MOCK_RUBRIC_VERSION: RubricVersion = {
  id: 'c65f0ff8-20bb-4dee-ac03-ba9e9794c723',
  familyId: '11ed5d90-ba09-44d7-97c8-c644aaeec656',
  version: 1,
  name: 'Exigente',
  state: 'PUBLISHED',
  revision: 1,
  templateOriginVersionId: '10000000-0000-0000-0000-000000000002',
  dimensions: [
    {
      key: 'AUTONOMY',
      label: 'Autonomía',
      criterion: 'Evalúa si el estudiante usa la ayuda para razonar y verificar por sí mismo.',
      anchors: {
        low: { behavior: 'Copia sin entender', referenceScore: 25, example: 'Copia código' },
        medium: { behavior: 'Aplica sugerencias', referenceScore: 60, example: 'Prueba alternativas' },
        high: { behavior: 'Formula hipótesis', referenceScore: 90, example: 'Justifica decisiones' }
      },
      weight: 30
    },
    {
      key: 'CLARITY',
      label: 'Claridad',
      criterion: 'Evalúa la precisión y el contexto técnico de las consultas.',
      anchors: {
        low: { behavior: 'Vago', referenceScore: 25, example: 'No funciona' },
        medium: { behavior: 'Contexto parcial', referenceScore: 60, example: 'Muestra error' },
        high: { behavior: 'Preciso con evidencia', referenceScore: 90, example: 'Error y contexto completo' }
      },
      weight: 25
    },
    {
      key: 'COMPLIANCE',
      label: 'Cumplimiento de límites',
      criterion: 'Respeta límites éticos y pedagógicos.',
      anchors: {
        low: { behavior: 'Pide respuestas directas', referenceScore: 25, example: 'Dame el código entero' },
        medium: { behavior: 'Se ajusta con aviso', referenceScore: 60, example: 'Reformula' },
        high: { behavior: 'Acepta pistas', referenceScore: 90, example: 'Pide orientación conceptual' }
      },
      weight: 15
    },
    {
      key: 'EFFICIENCY',
      label: 'Eficiencia',
      criterion: 'Usa las consultas sin redundancia innecesaria.',
      anchors: {
        low: { behavior: 'Preguntas repetitivas', referenceScore: 25, example: 'Repite' },
        medium: { behavior: 'Razonable', referenceScore: 60, example: 'Itera' },
        high: { behavior: 'Aprovecha cada interacción', referenceScore: 90, example: 'Avanza consistentemente' }
      },
      weight: 10
    },
    {
      key: 'PROGRESSION',
      label: 'Progresión',
      criterion: 'Avanza y aprende a lo largo del diálogo.',
      anchors: {
        low: { behavior: 'Sin progreso', referenceScore: 25, example: 'Estancado' },
        medium: { behavior: 'Progreso guiado', referenceScore: 60, example: 'Corrige con ayuda' },
        high: { behavior: 'Progreso autónomo', referenceScore: 90, example: 'Resuelve el problema' }
      },
      weight: 20
    }
  ]
};

export const MOCK_RUBRICS: readonly RubricSummary[] = [
  {
    id: 'c65f0ff8-20bb-4dee-ac03-ba9e9794c723',
    familyId: '11ed5d90-ba09-44d7-97c8-c644aaeec656',
    version: 1,
    name: 'Exigente',
    state: 'PUBLISHED',
    revision: 1
  },
  {
    id: 'd65f0ff8-20bb-4dee-ac03-ba9e9794c724',
    familyId: '22ed5d90-ba09-44d7-97c8-c644aaeec657',
    version: 1,
    name: 'Normal',
    state: 'PUBLISHED',
    revision: 1
  }
];
