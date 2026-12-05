import { clsx, type ClassValue } from 'clsx';
import { twMerge } from 'tailwind-merge';

/** 合并 className，后写的 Tailwind 原子类覆盖先写的。 */
export function cn(...inputs: ClassValue[]): string {
  return twMerge(clsx(inputs));
}
