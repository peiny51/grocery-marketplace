import type { Values } from './product'

/** Formats stored specification pairs in a compact, readable order. */
export function formatSpecifications(specifications: Values) {
  return Object.entries(specifications).map(([key, value]) => `${key}: ${value}`).join(' · ')
}
