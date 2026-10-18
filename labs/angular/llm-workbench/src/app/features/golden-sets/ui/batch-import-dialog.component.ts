import { ChangeDetectionStrategy, Component, input, output, signal } from '@angular/core';
import { CdkTrapFocus } from '@angular/cdk/a11y';
import { GenericButton, GenericCallout, GenericDisclosure, GenericDrawer, GenericTextarea } from '@2026-p4-fe/ui';

@Component({
  selector: 'wb-batch-import-dialog',
  standalone: true,
  imports: [CdkTrapFocus, GenericButton, GenericCallout, GenericDisclosure, GenericDrawer, GenericTextarea],
  templateUrl: './batch-import-dialog.component.html',
  styleUrl: './batch-import-dialog.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class BatchImportDialogComponent {
  readonly versionId = input.required<string>();
  readonly importData = output<{ format: 'JSON'; rows: readonly Record<string, unknown>[] }>();
  readonly cancelRequested = output<void>();

  readonly jsonContent = signal('');
  readonly parseError = signal<string | null>(null);
  readonly copyMessage = signal<string | null>(null);

  readonly exampleJson = `[
  {
    "transcript": [
      { "role": "STUDENT", "content": "No sé cómo empezar." },
      { "role": "TUTOR", "content": "¿Qué datos recibís y qué resultado necesitás obtener?" },
      { "role": "STUDENT", "content": "Recibo una lista y necesito encontrar el mayor valor." },
      { "role": "TUTOR", "content": "¿Qué valor podrías tomar como referencia inicial?" }
    ],
    "challengeContext": { "statement": "Reemplazar por el enunciado del desafío." },
    "author": "docente",
    "reference_scores": {
      "AUTONOMY": 80,
      "CLARITY": 85,
      "PROGRESSION": 90,
      "COMPLIANCE": 95,
      "EFFICIENCY": 80
    },
    "score_justifications": {
      "AUTONOMY": "Invita al estudiante a construir su razonamiento.",
      "CLARITY": "Las preguntas son concretas.",
      "PROGRESSION": "La ayuda avanza paso a paso.",
      "COMPLIANCE": "No entrega la solución completa.",
      "EFFICIENCY": "Orienta sin desviarse del problema."
    }
  }
]`;

  readonly generationPrompt = `Generá entre 3 y 5 casos para un Golden Set de tutoría educativa.\n\nDesafío y contexto:\n[PEGAR AQUÍ EL ENUNCIADO Y LOS OBJETIVOS PEDAGÓGICOS]\n\nReglas:\n- Usá conversaciones realistas con varios turnos entre estudiante y tutor.\n- No incluyas nombres, correos, teléfonos ni otros datos personales reales.\n- Usá exclusivamente los roles STUDENT y TUTOR.\n- El tutor debe orientar con preguntas y pistas, sin resolver el desafío por completo.\n- En cada caso incluí challengeContext.statement, author y puntajes enteros de 0 a 100 para AUTONOMY, CLARITY, PROGRESSION, COMPLIANCE y EFFICIENCY.\n- Incluí una justificación breve por dimensión en score_justifications.\n- Respondé únicamente con un arreglo JSON válido, sin Markdown ni explicaciones.\n- Respetá los nombres de propiedades y la estructura de esta plantilla:\n${this.exampleJson}`;

  async copy(value: string): Promise<void> {
    try {
      await navigator.clipboard.writeText(value);
      this.copyMessage.set('Copiado. Ya podés pegarlo en tu IA.');
    } catch {
      this.copyMessage.set('No se pudo copiar automáticamente. Seleccioná y copiá el texto.');
    }
  }

  useTemplate(): void {
    this.jsonContent.set(this.exampleJson);
    this.parseError.set(null);
  }

  onProcess(): void {
    try {
      this.parseError.set(null);
      const parsed = JSON.parse(this.jsonContent());
      const rows = Array.isArray(parsed) ? parsed : (parsed.rows ?? [parsed]);
      if (!Array.isArray(rows) || rows.length === 0) {
        this.parseError.set('El JSON debe contener un arreglo de casos no vacío');
        return;
      }
      this.importData.emit({ format: 'JSON', rows });
    } catch (err: unknown) {
      this.parseError.set(`JSON inválido: ${(err as Error).message}`);
    }
  }
}
