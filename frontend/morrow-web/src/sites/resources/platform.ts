import { platformResources } from '../../portal/schema'
import { prototypeMode } from '../../lib/mode'
import { platformExtras } from './extra'
export const siteResources = () =>
  prototypeMode ? platformResources : [...platformResources, ...platformExtras]
