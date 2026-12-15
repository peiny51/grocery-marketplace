import type { CapacitorConfig } from '@capacitor/cli'

const developmentUrl = process.env.MARKETPLACE_MOBILE_DEV_URL
if (developmentUrl && developmentUrl !== 'http://127.0.0.1:8088') {
  throw new Error('MARKETPLACE_MOBILE_DEV_URL must be http://127.0.0.1:8088 for the USB debug demo.')
}

const config: CapacitorConfig = {
  appId: 'com.marketplace.mobile',
  appName: 'Marketplace',
  webDir: 'www',
  // Point debug builds at local Nginx to use the storefront's existing same-origin session.
  ...(developmentUrl ? { server: { url: developmentUrl, cleartext: true } } : {}),
}

export default config
