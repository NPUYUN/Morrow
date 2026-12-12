import { merchantResources, platformResources } from '../../portal/schema'
import { prototypeMode } from '../../lib/mode'
import { merchantExtras, platformExtras } from './extra'
export function siteResources(role: 'merchant' | 'platform') {
  return role === 'merchant'
    ? [...merchantResources, ...(prototypeMode ? [] : merchantExtras)]
    : [...platformResources, ...(prototypeMode ? [] : platformExtras)]
}
