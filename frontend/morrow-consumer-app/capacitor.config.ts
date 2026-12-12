import type { CapacitorConfig } from '@capacitor/cli'
const config: CapacitorConfig = {
  appId: 'cn.morrow.consumer',
  appName: '鑫动商城',
  webDir: 'dist',
  loggingBehavior: 'none',
  server: { hostname: 'app.morrow.local', androidScheme: 'https' },
  android: { allowMixedContent: process.env.MORROW_APP_LOCAL_DEBUG === 'true' },
  plugins: { CapacitorHttp: { enabled: true } },
}
export default config
