type Mode = 'prototype' | 'remote'

export const configuration: { mode: Mode; gateway: string } = {
  mode: 'remote',
  gateway: 'http://127.0.0.1:8000',
}

export const remoteMode = configuration.mode === 'remote'

export function gatewayUrl(path: string) {
  if (!remoteMode) throw new Error('当前为离线体验。')
  if (!/^\/mall4cloud_[a-z_]+\//.test(path)) throw new Error('商城接口路径无效。')
  const base = configuration.gateway.replace(/\/$/, '')
  if (!/^https:\/\/[^/@?#]+$/.test(base)) {
    const desktop = wx.getSystemInfoSync().platform === 'devtools'
    if (!desktop || !/^http:\/\/(?:127\.0\.0\.1|localhost)(?::\d+)?$/.test(base))
      throw new Error('请为小程序配置已登记的 HTTPS 网关域名。')
  }
  return base + path
}
