import { ChangeDetectionStrategy, Component, computed, inject, input, OnInit, output, signal } from '@angular/core';
import { CdkTrapFocus } from '@angular/cdk/a11y';
import { GenericButton, GenericCallout, GenericDisclosure, GenericDrawer, GenericInput, GenericTextarea } from '@2026-p4-fe/ui';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type { ChatMessage, GoldenSetCaseDetail, GoldenSetCaseInput } from '../models/golden-set.models';

@Component({
  selector: 'wb-case-form-dialog',
  standalone: true,
  imports: [CdkTrapFocus, GenericButton, GenericCallout, GenericDisclosure, GenericDrawer, GenericInput, GenericTextarea],
  templateUrl: './case-form-dialog.component.html',
  styleUrl: './case-form-dialog.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class CaseFormDialogComponent implements OnInit {
  private readonly context = inject(WorkbenchContextStore);
  readonly save = output<{ readonly caseId: string | null; readonly input: GoldenSetCaseInput }>();
  readonly cancelRequested = output<void>();
  readonly dimensionKeys = input<readonly string[]>([]);
  readonly initialCase = input<GoldenSetCaseDetail | null>(null);

  readonly conversation = signal('');
  readonly challenge = signal('');
  readonly parseError = signal<string | null>(null);
  readonly copyMessage = signal<string | null>(null);
  readonly transcript = signal<readonly ChatMessage[]>([]);
  readonly canSave = computed(() => this.transcript().length >= 2 && this.parseError() === null);

  readonly conversationExample = `ESTUDIANTE: No sé cómo empezar.\nTUTOR: ¿Qué datos recibís y qué resultado necesitás obtener?\nESTUDIANTE: Recibo una lista y necesito encontrar el mayor valor.\nTUTOR: ¿Qué valor podrías tomar como referencia inicial?`;

  readonly conversationPrompt = computed(() => {
    const challenge = this.challenge().trim() || '[EL DOCENTE DESCRIBE AQUÍ EL DESAFÍO, EL NIVEL DEL CURSO Y QUÉ APRENDIZAJE QUIERE OBSERVAR]';
    return `Creá desde cero una conversación de ejemplo para un caso de Golden Set de un tutor educativo. Basate en la descripción docente siguiente; no conviertas ni supongas que existe una conversación previa.\n\nDescripción del desafío y objetivo pedagógico:\n${challenge}\n\nGenerá un único diálogo realista de varios turnos entre un estudiante ficticio y el tutor. El estudiante debe mostrar una duda o error verosímil relacionado con el desafío. El tutor debe ayudar con preguntas y pistas graduales, promover el razonamiento propio y no revelar la solución completa. Mantené los mensajes breves y coherentes con el nivel indicado. No uses nombres ni datos personales.\n\nDevolvé únicamente los mensajes, uno por línea, con este formato exacto para poder pegarlos en el formulario:\nESTUDIANTE: texto del mensaje\nTUTOR: texto del mensaje\nESTUDIANTE: siguiente mensaje\nTUTOR: siguiente respuesta\n\nNo agregues títulos, numeración, comentarios, puntajes ni bloques Markdown.`;
  });

  readonly autonomy = signal<number | null>(null);
  readonly clarity = signal<number | null>(null);
  readonly compliance = signal<number | null>(null);
  readonly efficiency = signal<number | null>(null);
  readonly progression = signal<number | null>(null);
  readonly customScores = signal<Record<string, number | null>>({});
  readonly customScoresComplete = computed(() => this.dimensionKeys().every((key) => {
    const score = this.customScores()[key];
    return score !== null && score !== undefined && Number.isInteger(score) && score >= 0 && score <= 100;
  }));
  readonly standardScoresComplete = computed(() =>
    [this.autonomy(), this.clarity(), this.compliance(), this.efficiency(), this.progression()]
      .every((score) => score !== null && Number.isInteger(score) && score >= 0 && score <= 100)
  );
  readonly scoresComplete = computed(() => this.dimensionKeys().length > 0
    ? this.customScoresComplete()
    : this.standardScoresComplete());

  ngOnInit(): void {
    const current = this.initialCase();
    if (current === null) return;
    this.challenge.set(String(current.challengeContext?.['statement'] ?? ''));
    this.conversation.set(current.transcript.map((message) => `${message.role === 'STUDENT' ? 'ESTUDIANTE' : 'TUTOR'}: ${message.content}`).join('\n'));
    this.transcript.set(current.transcript);
    this.autonomy.set(current.referenceScores['AUTONOMY'] ?? this.autonomy());
    this.clarity.set(current.referenceScores['CLARITY'] ?? this.clarity());
    this.compliance.set(current.referenceScores['COMPLIANCE'] ?? this.compliance());
    this.efficiency.set(current.referenceScores['EFFICIENCY'] ?? this.efficiency());
    this.progression.set(current.referenceScores['PROGRESSION'] ?? this.progression());
    this.customScores.set(Object.fromEntries(this.dimensionKeys().map((key) => [key, current.referenceScores[key] ?? null])));
  }

  updateCustomScore(key: string, value: string | number | null): void {
    const parsed = value === '' || value === null ? null : Number(value);
    this.customScores.update((scores) => ({ ...scores, [key]: parsed }));
  }

  async copyConversationPrompt(): Promise<void> {
    try {
      await navigator.clipboard.writeText(this.conversationPrompt());
      this.copyMessage.set('Prompt copiado. Describí el desafío arriba, copialo de nuevo si lo modificás y pegá aquí el diálogo generado.');
    } catch {
      this.copyMessage.set('No se pudo copiar automáticamente. Podés seleccionar el texto de ayuda y copiarlo.');
    }
  }

  useConversationExample(): void {
    this.conversation.set(this.conversationExample);
    this.parseConversation(this.conversationExample);
  }

  onConversationChange(value: string): void {
    this.conversation.set(value);
    this.parseConversation(value);
  }

  onSubmit(): void {
    const transcript = this.transcript();
    if (!this.canSave() || !this.challenge().trim() || !this.scoresComplete()) {
      return;
    }

    const packScores: Record<string, number> = Object.fromEntries(
      this.dimensionKeys().map((key) => [key, Number(this.customScores()[key])])
    );
    const referenceScores = this.dimensionKeys().length > 0
      ? packScores
      : {
        AUTONOMY: this.autonomy() as number,
        CLARITY: this.clarity() as number,
        COMPLIANCE: this.compliance() as number,
        EFFICIENCY: this.efficiency() as number,
        PROGRESSION: this.progression() as number
      };

    const input: GoldenSetCaseInput = {
      transcript,
      challengeContext: { ...(this.initialCase()?.challengeContext ?? {}), statement: this.challenge().trim() },
      ...(this.initialCase()?.metadata === undefined ? {} : { metadata: this.initialCase()?.metadata }),
      author: this.context.actorId(),
      referenceScores,
      ...(this.initialCase()?.referenceFeedback === undefined
        ? {} : { referenceFeedback: this.initialCase()?.referenceFeedback })
    };

    this.save.emit({ caseId: this.initialCase()?.id ?? null, input });
  }

  private parseConversation(value: string): void {
    const messages: { role: 'STUDENT' | 'TUTOR'; content: string }[] = [];
    let error: string | null = null;
    for (const [index, line] of value.split(/\r?\n/).entries()) {
      if (!line.trim()) continue;
      const match = line.match(/^\s*(ESTUDIANTE|ALUMNO|STUDENT|TUTOR|BOT|ASISTENTE)\s*:\s*(.*)$/i);
      if (match) {
        const speaker = match[1].toUpperCase();
        const role = ['TUTOR', 'BOT', 'ASISTENTE'].includes(speaker) ? 'TUTOR' : 'STUDENT';
        if (!match[2].trim()) {
          error = `Falta el texto del mensaje en la línea ${index + 1}.`;
          break;
        }
        messages.push({ role, content: match[2].trim() });
      } else if (messages.length > 0) {
        messages[messages.length - 1].content += `\n${line.trim()}`;
      } else {
        error = `La línea ${index + 1} debe comenzar con ESTUDIANTE: o TUTOR:.`;
        break;
      }
    }
    if (error === null && messages.length < 2) {
      error = 'Agregá al menos dos mensajes, uno del estudiante y otro del tutor.';
    }
    if (error === null && (!messages.some((message) => message.role === 'STUDENT')
      || !messages.some((message) => message.role === 'TUTOR'))) {
      error = 'La conversación debe incluir mensajes del estudiante y del tutor.';
    }
    this.parseError.set(error);
    this.transcript.set(messages);
  }
}
