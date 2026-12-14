import { consumerPageRoutes } from './consumer'
import { legacyAdminRoutes } from './legacy'
export const routes = [...legacyAdminRoutes, ...consumerPageRoutes]
