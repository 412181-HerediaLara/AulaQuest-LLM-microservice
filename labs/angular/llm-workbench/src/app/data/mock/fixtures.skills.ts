import type {
  ContextBudgetEstimate,
  CourseSkillAttachment,
  EvaluatorSkillSummary,
  EvaluatorSkillVersion
} from '../../features/skills/models/skill.models';

export const MOCK_EVALUATOR_SKILLS: readonly EvaluatorSkillSummary[] = [
  {
    skillKey: 'code-review-pedagogy',
    name: 'Revisión Pedagógica de Código',
    description: 'Prioriza que el alumno aprenda el por qué de una optimización sin entregar código listo.',
    toolType: 'MARKDOWN_PROMPT',
    isActive: true,
    tags: ['pedagogia', 'codigo', 'socratico'],
    isFavorite: true
  },
  {
    skillKey: 'strict-compliance-enforcer',
    name: 'Control Estricto de Límites',
    description: 'Detecta intentos de inyección de prompts y pedidos directos de resolución.',
    toolType: 'MARKDOWN_PROMPT',
    isActive: false,
    tags: ['seguridad', 'compliance'],
    isFavorite: false
  }
];

export const MOCK_SKILL_VERSION: EvaluatorSkillVersion = {
  skillVersionId: 'v1000000-0000-0000-0000-000000000001',
  artifactId: 'a1000000-0000-0000-0000-000000000001',
  skillKey: 'code-review-pedagogy',
  name: 'Revisión Pedagógica de Código',
  description: 'Prioriza que el alumno aprenda el por qué de una optimización sin entregar código listo.',
  version: 1,
  state: 'AVAILABLE',
  contentHash: 'a'.repeat(64),
  contentMarkdown: '# Directiva Pedagógica\nEvalúa si el estudiante formula hipótesis antes de pedir ayuda.'
};

export const MOCK_COURSE_ATTACHMENTS: readonly CourseSkillAttachment[] = [
  {
    skillKey: 'code-review-pedagogy',
    name: 'Revisión Pedagógica de Código',
    description: 'Prioriza que el alumno aprenda el por qué de una optimización sin entregar código listo.',
    version: 1,
    isActive: true,
    tags: ['pedagogia', 'codigo', 'socratico'],
    isFavorite: true
  }
];

export const MOCK_CONTEXT_ESTIMATE: ContextBudgetEstimate = {
  model: 'unknown',
  estimatedTokens: 420,
  limitTokens: 8192,
  components: { 'code-review-pedagogy': 420 },
  exactTokenizer: false,
  withinLimit: true
};
