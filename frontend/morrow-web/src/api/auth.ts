import { request } from './client'
import { sessionType, siteRole } from '../lib/site'

interface TokenInfo {
  accessToken: string
  expiresIn: number
  sysType: number
}
export const authApi = {
  async login(principal: string, credentials: string) {
    const result = await request<TokenInfo>('POST', '/mall4cloud_auth/ua/login', {
      data: { principal, credentials, sysType: sessionType },
    })
    if (!result.accessToken) throw new Error('登录响应缺少会话信息，请重试。')
    if (siteRole !== 'unified' && result.sysType !== sessionType)
      throw new Error('登录身份与当前网站不匹配，请使用对应账号。')
    return result
  },
  logout: () => request<void>('POST', '/mall4cloud_auth/login_out'),
}
