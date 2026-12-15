import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { errorMessage, request } from '../../shared/api'
import { storefrontCategoriesKey } from '../category/categories'

export interface StorefrontCategory {
  id: number
  name: string
  parentId: number | null
}

/** Keeps shopper data current on navigation and leaves failed requests for explicit retry. */
export const liveStorefrontQuery = {
  gcTime: 0,
  networkMode: 'always',
  retry: false,
  refetchOnWindowFocus: false,
  refetchOnReconnect: false,
} as const

/** Shares one cancellable directory request across storefront navigation and pages. */
export function useStorefrontCategories() {
  const directory = useQuery({
    queryKey: storefrontCategoriesKey,
    // Pass the library's cancellation signal to the existing API client.
    queryFn: ({ signal }) => request<StorefrontCategory[]>('/categories', 'GET', undefined, signal),
    staleTime: 60_000,
    retry: 1,
    refetchOnWindowFocus: false,
  })
  return {
    categories: computed(() => directory.data.value ?? []),
    loading: directory.isPending,
    error: computed(() => !directory.data.value && directory.error.value ? errorMessage(directory.error.value) : ''),
  }
}
