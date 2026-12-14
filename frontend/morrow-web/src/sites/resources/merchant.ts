import { merchantResources } from '../../portal/schema'
import { prototypeMode } from '../../lib/mode'
import type { Resource } from '../../portal/schema'
import { merchantExtras } from './extra'
const returnAddress: Resource = {
  key: 'return-address',
  title: '退货地址',
  group: '店铺',
  api: '/mall4cloud_multishop/m/return-address',
  columns: [],
  fields: [],
}
export const siteResources = () =>
  prototypeMode ? merchantResources : [...merchantResources, returnAddress, ...merchantExtras]
