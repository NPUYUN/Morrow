declare const __MORROW_SITE__: 'unified' | 'consumer' | 'merchant' | 'platform'

declare module '@prototype/toolbar' {
  const component: import('vue').Component
  export default component
}
declare module '@prototype/directory-link' {
  const component: import('vue').Component
  export default component
}

declare module '@site/routes' {
  export const routes: import('vue-router').RouteRecordRaw[]
}
declare module '@site/resources' {
  export function siteResources(role: 'merchant' | 'platform'): import('./portal/schema').Resource[]
}
