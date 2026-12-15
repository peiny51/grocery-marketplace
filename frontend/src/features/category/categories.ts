import { request } from '../../shared/api'

export const storefrontCategoriesKey = ['storefront', 'categories'] as const

export interface Category {
  id: number
  name: string
  parentId: number | null
  enabled: boolean
}

/** Loads categories for the catalog administration screens. */
export function loadCategories(signal?: AbortSignal) {
  return request<Category[]>('/admin/categories', 'GET', undefined, signal)
}

/** Returns the category breadcrumb from the root to the supplied category. */
export function categoryPath(categoryId: number, categories: ReadonlyMap<number, Pick<Category, 'id' | 'name' | 'parentId'>>): string {
  const names: string[] = []
  const visited = new Set<number>()
  let category = categories.get(categoryId)
  while (category && !visited.has(category.id)) {
    names.push(category.name)
    visited.add(category.id)
    category = category.parentId === null ? undefined : categories.get(category.parentId)
  }
  return names.reverse().join(' / ')
}
