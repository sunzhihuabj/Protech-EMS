/**
 * 运行时主题（UID-04 §三 · D-UI-01）：CSS 变量令牌层 + ProtechTheme 运行时引擎。
 * 旧 link 切换链路已废弃（D-UI-01 否决预编译 CSS 切 link：闪烁/无 180ms 过渡/包体超重）。
 * 兼容旧调用：applyTheme(themeKey) 保留；新增 applyMode/applyDensity（明暗与密度三档）。
 * 偏好持久化：引擎写 localStorage(protech:ui:pref:v1) + 多标签 storage 同步；
 *            服务端 sys_user.theme_code 双写由 store.saveTheme 完成（多端一致）。
 */
import tokens from './tokens.json'
import ProtechTheme from './index'

/** 预览用角色色（亮/暗各取一份）：外观面板的品牌卡片按模式各画一张缩略图，色值直接来自 tokens.json */
function preview(m) {
  return { bg: m['bg'], ink: m['ink'], ink3: m['ink-3'], line: m['line'], btn: m['btn-pri-bg'], btnInk: m['btn-pri-ink'] }
}

/** 21 套主题元数据（t1~t14 基础 14 套 + t15~t20 大厂品牌风格 6 套 + t21 新版默认；小样A「深岩」即 t1）。
 *  名称/档位/主色梯度/分组，供外观面板渲染；色值唯一来源 tokens.json。
 *  group：base=基础主题（渐变色块卡片）；brand=品牌风格（亮暗双面缩略图卡片 + 取值说明 note）；
 *  next=新版默认（R43 控制台重设计，面板置顶）。
 *  品牌主题暗态的主色可能与亮态不同（tokens.json 的 dark-pri），darkPri 取暗态实际那一档。 */
export const THEMES = tokens.themes.map(t => ({
  key: t.key,
  name: t.name,
  grade: t.grade,
  p500: t.pri['500'],
  p800: t.pri['800'],
  group: t.group || 'base',
  note: t.note || '',
  light: preview(t.light),
  dark: preview(t.dark),
  darkPri: (t['dark-pri'] || t.pri)['500'],
  shape: t.shape || {}
}))

export const MODES = [
  { key: 'light', name: '亮色' },
  { key: 'dark', name: '暗色' },
  { key: 'system', name: '跟随系统' }
]

export const DENSITIES = [
  { key: 'standard', name: '标准（行高 36）' },
  { key: 'comfortable', name: '舒适（行高 44）' },
  { key: 'compact', name: '紧凑（行高 32）' }
]

/** 主题建议密度（重设计 2026-11-21）：B 云白=舒适(44)、C 玄青=紧凑(32)，其余=标准(36)。
 *  R42 品牌风格：IBM 碳蓝=紧凑（Carbon 规范原话 "Content is dense by design"），其余不动。
 *  切换主题时随动到建议密度，用户可在外观页再手调；手调结果仍按引擎偏好持久化。 */
const THEME_DENSITY = { t13: 'comfortable', t14: 'compact', t18: 'compact' }
/** 主题建议明暗（重设计 2026-11-21）：C 玄青=暗色优先（小样 C 核心语言）。
 *  R42 品牌风格：Linear 靛紫=暗色优先（Linear 规范只记录了暗色面，亮面是派生的），其余不动。 */
const THEME_MODE = { t14: 'dark', t15: 'dark' }
/** R29-UI 随动回退侧门键：进入暗色随动主题前记住用户原 mode，离开时恢复。
 *  不入偏好三元 JSON（{theme,mode,density} 漫游契约不变），仅本机辅助记忆；
 *  用户手动设置明暗（applyMode）即清——显式设置永远优先于随动记忆。 */
const PREV_MODE_KEY = 'protech:ui:pref:prevMode'

function prevModeStore(action, value) {
  try {
    if (action === 'get') return localStorage.getItem(PREV_MODE_KEY)
    if (action === 'set') localStorage.setItem(PREV_MODE_KEY, value)
    if (action === 'clear') localStorage.removeItem(PREV_MODE_KEY)
  } catch (e) { /* 无痕模式忽略 */ }
  return null
}

/** 兼容旧 API：切换主题（persist 参数保留以兼容调用点，持久化由引擎统一收口） */
export function applyTheme(themeKey, persist = true) {
  if (ProtechTheme && ProtechTheme.setTheme) {
    const prevTheme = ProtechTheme.get ? ProtechTheme.get().theme : null
    const wasSuggested = prevTheme && THEME_MODE[prevTheme]
    ProtechTheme.setTheme(themeKey, { defer: 120 })
    const suggested = THEME_DENSITY[themeKey]
    if (suggested && ProtechTheme.setDensity) {
      ProtechTheme.setDensity(suggested)
    }
    const suggestedMode = THEME_MODE[themeKey]
    if (suggestedMode && ProtechTheme.setMode) {
      // 进入随动主题：记住用户当前 mode（仅首次，重复切回不覆盖用户原值）
      if (!wasSuggested && prevModeStore('get') == null && ProtechTheme.get) {
        prevModeStore('set', ProtechTheme.get().mode || 'light')
      }
      ProtechTheme.setMode(suggestedMode)
    } else if (wasSuggested && ProtechTheme.setMode) {
      // R29-UI：离开暗色随动主题——恢复进入前的用户 mode（记忆语义，R21 偏好漫游本意）
      const restore = prevModeStore('get')
      if (restore) {
        ProtechTheme.setMode(restore)
      }
      prevModeStore('clear')
    }
  }
}

/** 明暗模式：light / dark / system（UID-04 §三，禁止业务层直写 dataset）。
 *  用户显式设置即清随动回退记忆（显式设置优先）。
 *  explicit=false 表示"原样回放已保存的偏好"（store.fetchMe 恢复服务端偏好时用），不算用户显式设置——
 *  R42 修复：此前保存偏好 → fetchMe 回放 applyMode(pref.mode) 会把刚记下的 prevMode 立刻清掉，
 *  进暗色随动主题再离开时用户的原明暗恢复不回来。 */
export function applyMode(mode, explicit = true) {
  if (ProtechTheme && ProtechTheme.setMode) {
    ProtechTheme.setMode(mode)
    if (explicit) prevModeStore('clear')
  }
}

/** 密度：standard(36) / comfortable(44) / compact(32)，仅改行高与单元格留白（UID-00 A-02） */
export function applyDensity(density) {
  if (ProtechTheme && ProtechTheme.setDensity) {
    ProtechTheme.setDensity(density)
  }
}

/** 清除本地偏好并回到引擎默认（t21 + system + standard）；服务端偏好由调用方另行清空。
 *  不传 defaultTheme 时回落新版默认主题 t21（R43；须与引擎 DEFAULTS.theme / 系统参数 app.theme.default 同值） */
export function resetLocalTheme(defaultTheme) {
  try { localStorage.removeItem('protech:ui:pref:v1') } catch (e) { /* 无痕模式忽略 */ }
  applyTheme(defaultTheme || 't21')
  applyMode('system')
  applyDensity('standard')
}

export function currentTheme() {
  if (ProtechTheme && ProtechTheme.get) {
    return ProtechTheme.get().theme
  }
  return document.documentElement.getAttribute('data-theme') || 't21'
}

export default { applyTheme, applyMode, applyDensity, resetLocalTheme, currentTheme, THEMES, MODES, DENSITIES }
