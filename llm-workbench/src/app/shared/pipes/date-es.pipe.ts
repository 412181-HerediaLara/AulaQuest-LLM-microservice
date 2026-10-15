import { Pipe, type PipeTransform } from '@angular/core';

const DEFAULT_OPTIONS: Intl.DateTimeFormatOptions = {
  dateStyle: 'medium',
  timeStyle: 'short'
};

/** Formatea fechas ISO en formato `es-AR` (con fallback seguro). */
@Pipe({ name: 'dateEs', standalone: true })
export class DateEsPipe implements PipeTransform {
  transform(
    value: string | number | Date | null | undefined,
    options?: Intl.DateTimeFormatOptions
  ): string {
    if (value === null || value === undefined || value === '') {
      return '';
    }
    const date = value instanceof Date ? value : new Date(value);
    if (Number.isNaN(date.getTime())) {
      return '';
    }
    return new Intl.DateTimeFormat('es-AR', options ?? DEFAULT_OPTIONS).format(date);
  }
}
