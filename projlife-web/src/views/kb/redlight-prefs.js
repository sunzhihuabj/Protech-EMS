/**
 * 红灯预警模块·界面偏好与分级元数据（R45，docs/KB-REDLIGHT-ROLES.md §三）。
 * 纯函数模块（可被 vitest 直测）：偏好读写（localStorage，键 pl:kb:redpref:v1）
 * 与 severity 展示元数据。服务端偏好（/auth/me/theme）只承载主题三元组，
 * 页面级偏好按项目惯例落 localStorage（与侧栏 SIDEBAR_KEY 同策略）。
 */

export const RED_PREF_KEY = 'pl:kb:redpref:v1'

/** 预警分级视觉元数据：label / tag 语义色 / 图形色（全部走主题令牌，禁自创 hex） */
export const SEVERITY_META = {
  CRITICAL: { label: '危急', tag: 'danger', color: 'var(--danger, #C0392B)' },
  HIGH: { label: '高', tag: 'danger', color: 'var(--warn-ink, #B7791F)' },
  MEDIUM: { label: '关注', tag: 'warning', color: 'var(--pri-500, #1F7B8C)' }
}

/** 缺省偏好：危急+高默认可见（关注级折叠）、按严重度排序、表格视图、标准密度 */
export function defaultRedPref() {
  return {
    orderBy: 'severity',
    mineOnly: false,
    levels: ['CRITICAL', 'HIGH'],
    density: 'standard',
    view: 'table',
    showStats: true
  }
}

/** 读取偏好：损坏/半缺省数据一律回退到缺省值再按键合并（健壮性：localStorage 可被手改） */
export function loadRedPref() {
  const base = defaultRedPref()
  try {
    const raw = window.localStorage.getItem(RED_PREF_KEY)
    if (!raw) {
      return base
    }
    const saved = JSON.parse(raw)
    if (!saved || typeof saved !== 'object') {
      return base
    }
    const merged = Object.assign({}, base, saved)
    // levels 只允许已知档位，且至少保留一档
    const legal = ['CRITICAL', 'HIGH', 'MEDIUM']
    merged.levels = (Array.isArray(merged.levels) ? merged.levels : [])
      .filter(l => legal.indexOf(l) !== -1)
    if (merged.levels.length === 0) {
      merged.levels = base.levels
    }
    return merged
  } catch (e) {
    return base
  }
}

export function saveRedPref(pref) {
  try {
    window.localStorage.setItem(RED_PREF_KEY, JSON.stringify(pref))
  } catch (e) {
    /* 无痕模式等场景静默失败：偏好仅本次会话生效 */
  }
}

/** 严重度排序权重（与后端 KbRedLightService.severityRank 同口径） */
export function severityRank(severity) {
  if (severity === 'CRITICAL') {
    return 0
  }
  return severity === 'HIGH' ? 1 : 2
}
