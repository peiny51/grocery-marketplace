const cad = new Intl.NumberFormat('en-CA', { style: 'currency', currency: 'CAD' })

/** Formats an amount already expressed in Canadian dollars. */
export function money(amount: number) {
  return cad.format(amount)
}

/** Converts the catalog's integer cents to Canadian dollars for display. */
export function moneyFromCents(cents: number) {
  return money(cents / 100)
}
