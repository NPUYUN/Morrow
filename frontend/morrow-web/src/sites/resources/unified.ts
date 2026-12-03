import { merchantResources, platformResources } from '../../portal/schema'
export function siteResources(role: 'merchant' | 'platform') {
  return role === 'merchant' ? merchantResources : platformResources
}
