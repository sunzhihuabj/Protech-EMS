/**
 * 侧栏导航映射（UID-05 §二 路由总表）：permCode → 路由 / 图标。
 * 单一来源，两处消费：SidebarNode（菜单渲染）与 MainLayout（面包屑按菜单树反查父级）。
 */

/** permCode → 路由（后端菜单码 → 一级落位页） */
export const ROUTE_BY_CODE = {
  'menu:ai': '/ai/chat',
  'menu:workbench': '/workbench',
  'menu:approval': '/workbench/todo',
  'menu:crm': '/crm/opportunity',
  'menu:contract': '/ct/contract',
  'menu:project': '/prj/project',
  'menu:bid': '/bid/notice',
  'menu:plm': '/plm/bom',
  'menu:plm:bom': '/plm/bom',
  'menu:plm:pcs': '/plm/pcs',
  'menu:scm': '/scm/po',
  'menu:inv': '/inv/txn',
  'menu:mes': '/mes/order',
  'menu:qms': '/qms/inspection',
  'menu:qms:inspection': '/qms/inspection',
  'menu:qms:8d': '/qms/8d',
  'menu:qms:spc': '/qms/spc',
  'menu:qms:gauges': '/qms/gauges',
  'menu:eam': '/eam/asset',
  'menu:eng': '/eng/dispatch',
  'menu:cost': '/cost/report',
  'menu:kb': '/kb/board/TOTAL',
  'menu:mdm': '/mdm/project',
  'menu:arc': '/arc/archive',
  'menu:agt': '/agt/app',
  'menu:notification': '/workbench/message',
  'menu:system': '/sys/user',
  'menu:system:user': '/sys/user',
  'menu:system:role': '/sys/role',
  'menu:system:dept': '/sys/dept',
  'menu:system:dict': '/sys/dict',
  'menu:system:config': '/sys/config',
  'menu:system:log': '/sys/log',
  'menu:system:monitor': '/sys/monitor',
  'menu:system:file': '/sys/file',
  'menu:system:agent': '/sys/agent-config'
}

/** permCode → 图标（PtIcon 线框字形，全菜单覆盖；折叠态只显图标，靠它区分模块） */
export const ICON_BY_CODE = {
  'menu:ai': 'bot',
  'menu:workbench': 'layout-dashboard',
  'menu:notification': 'bell',
  'menu:crm': 'target',
  'menu:contract': 'file-signature',
  'menu:project': 'folder-kanban',
  'menu:bid': 'megaphone',
  'menu:plm': 'layers',
  'menu:plm:bom': 'layers',
  'menu:plm:pcs': 'workflow',
  'menu:scm': 'shopping-cart',
  'menu:inv': 'box',
  'menu:mes': 'factory',
  'menu:qms': 'badge-check',
  'menu:qms:inspection': 'clipboard-check',
  'menu:qms:8d': 'clipboard-list',
  'menu:qms:spc': 'chart-line',
  'menu:qms:gauges': 'gauge',
  'menu:eam': 'wrench',
  'menu:eng': 'pencil-ruler',
  'menu:cost': 'calculator',
  'menu:kb': 'chart-column',
  'menu:mdm': 'database',
  'menu:arc': 'archive',
  'menu:agt': 'network',
  'menu:system': 'settings',
  'menu:system:user': 'users',
  'menu:system:role': 'shield-check',
  'menu:system:dept': 'building-2',
  'menu:system:dict': 'book-open',
  'menu:system:config': 'sliders-horizontal',
  'menu:system:log': 'scroll-text',
  'menu:system:monitor': 'activity',
  'menu:system:file': 'folder-open',
  'menu:system:agent': 'cpu'
}

/** 未登记菜单码的兜底（与路由兜底同口径：开发态告警，不白屏） */
const FALLBACK_ROUTE = '/workbench'
const FALLBACK_ICON = 'circle-dot'

/** 菜单码 → 路由。未登记的回落工作台，并在开发环境 console.error（UID-04 §五 fail-closed） */
export function routeFor(code) {
  if (!ROUTE_BY_CODE[code]) {
    if (process.env.NODE_ENV !== 'production') {
      console.error('[sidebar] 未登记菜单码:', code)
    }
    return FALLBACK_ROUTE
  }
  return ROUTE_BY_CODE[code]
}

/** 当前路径对应的菜单路由（侧栏高亮键）：精确命中优先，否则取「路径以菜单路由为前缀」里最长的一条；都没有返回原路径 */
export function activeRoute(menus, path) {
  if (menuTrail(menus, path).length === 0) return path
  const routes = []
  const walk = nodes => (nodes || []).forEach(n => {
    if (n.children && n.children.length) return walk(n.children)
    const r = routeFor(n.permCode)
    if (path === r || path.indexOf(r + '/') === 0) routes.push(r)
  })
  walk(menus)
  routes.sort((a, b) => (b.length - a.length) || 0)
  return routes.length ? routes[0] : path
}

export function iconFor(code) {
  return ICON_BY_CODE[code] || FALLBACK_ICON
}

/**
 * 当前路径在菜单树里的名称轨迹（祖先 → 当前），取不到返回 []。
 * 先按叶子路由精确匹配；再按「路径以叶子路由为前缀」匹配（详情页挂在列表路由之下，
 * 自动得到所属模块）。同前缀的多条取路由最长者：/workbench 与 /workbench/todo 不互相误配。
 */
export function menuTrail(menus, path) {
  const hits = []
  const walk = (nodes, trail) => {
    (nodes || []).forEach(n => {
      const names = trail.concat(n.permName)
      if (n.children && n.children.length) return walk(n.children, names)
      const route = routeFor(n.permCode)
      if (path === route) hits.push({ len: route.length + 1, names })
      else if (path.indexOf(route + '/') === 0) hits.push({ len: route.length, names })
    })
  }
  walk(menus, [])
  if (!hits.length) return []
  hits.sort((a, b) => b.len - a.len)
  return hits[0].names
}
