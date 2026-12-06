/**
 * D3 前端第三测：src/theme/theme.js——mode 随动记忆语义（R32 验收 20：进入 t14
 * 记住用户原 mode，离开恢复，显式 applyMode 清记忆）。
 *
 * Mock 策略：
 * 1. localStorage —— vi.stubGlobal 打桩（后备 Map），可断言侧门键的存在与值；
 *    theme.js 全部 localStorage 访问已收敛在 prevModeStore / resetLocalTheme 两处，
 *    桩上一处覆盖全部路径。
 * 2. ProtechTheme 引擎 —— vi.mock('@/theme/index') 整体替换。theme.js 以相对路径
 *    `import ProtechTheme from './index'` 引擎，与别名 '@/theme/index' 解析到同一
 *    模块文件，mock 生效（含其 side-effect 的 protech-theme.js，node 环境下不可真载）。
 *    引擎 stub 的 setTheme/setMode/setDensity 反写可控 state，get() 返回当前快照，
 *    模拟真实引擎「切换即生效、theme 与 mode 互不影响」的最小语义。
 *
 * 不重构声明：ProtechTheme 依赖可 mock 干净，theme.js 无需改动（行为零变化）。
 * 运行：npx vitest run tests/theme.test.js
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

const PREV_MODE_KEY = 'protech:ui:pref:prevMode' // theme.js 侧门键（不入偏好三元 JSON）
const PREF_KEY = 'protech:ui:pref:v1'            // 引擎偏好三元 {theme,mode,density}

vi.mock('@/theme/index', () => {
  const state = { theme: 't1', mode: 'system', density: 'standard' }
  const engine = {
    setTheme: vi.fn(key => { state.theme = key }),
    setMode: vi.fn(m => { state.mode = m }),
    setDensity: vi.fn(d => { state.density = d }),
    setContrast: vi.fn(),
    subscribe: vi.fn(() => () => {}),
    get: vi.fn(() => ({ ...state }))
  }
  return { default: engine, __state: state }
})

import {
  applyTheme, applyMode, applyDensity, resetLocalTheme, currentTheme,
  THEMES, MODES, DENSITIES
} from '@/theme/theme'
import tokens from '@/theme/tokens.json'
import ProtechTheme, { __state } from '@/theme/index'

let kv // localStorage 桩的后备存储

beforeEach(() => {
  vi.clearAllMocks()
  __state.theme = 't1'
  __state.mode = 'system'
  __state.density = 'standard'
  kv = new Map()
  vi.stubGlobal('localStorage', {
    getItem: k => (kv.has(k) ? kv.get(k) : null),
    setItem: (k, v) => { kv.set(k, String(v)) },
    removeItem: k => { kv.delete(k) },
    clear: () => kv.clear()
  })
})

afterEach(() => { vi.unstubAllGlobals() })

describe('进入 t14：mode 随动 dark + prevMode 记住用户原 mode', () => {
  it('从 t1/light 进入：随动 dark，侧门键存 light（记忆先于随动写入）', () => {
    __state.theme = 't1'
    __state.mode = 'light'

    applyTheme('t14')

    expect(ProtechTheme.setTheme).toHaveBeenCalledWith('t14', { defer: 120 })
    expect(ProtechTheme.setDensity).toHaveBeenCalledWith('compact') // t14 建议密度随动
    expect(ProtechTheme.setMode).toHaveBeenCalledWith('dark')       // t14 建议明暗随动
    expect(kv.get(PREV_MODE_KEY)).toBe('light')                     // 记住的是随动前的用户 mode
  })

  it('用户原 mode=system 时原样记住（不做 light 归一）', () => {
    __state.mode = 'system'

    applyTheme('t14')

    expect(kv.get(PREV_MODE_KEY)).toBe('system')
  })

  it('引擎 mode 缺失（undefined/null）时兜底记 light', () => {
    __state.mode = undefined

    applyTheme('t14')

    expect(kv.get(PREV_MODE_KEY)).toBe('light')
  })
})

describe('重复进入 / 离开 t14 的记忆语义（R32 验收 20）', () => {
  it('已在 t14 再次 applyTheme(t14)：不覆盖已存 prevMode', () => {
    __state.mode = 'light'
    applyTheme('t14') // 第一次进入：存 light
    expect(kv.get(PREV_MODE_KEY)).toBe('light')

    applyTheme('t14') // 重复进入（重复调用/防抖场景）

    expect(kv.get(PREV_MODE_KEY)).toBe('light') // 原值不被覆盖
    expect(ProtechTheme.setMode).toHaveBeenLastCalledWith('dark')
  })

  it('离开 t14 到非随动主题：mode 恢复 prevMode + 侧门键清除', () => {
    __state.mode = 'light'
    applyTheme('t14') // 存 light，mode→dark
    ProtechTheme.setMode.mockClear()
    ProtechTheme.setDensity.mockClear()

    applyTheme('t1')

    expect(ProtechTheme.setMode).toHaveBeenCalledTimes(1)
    expect(ProtechTheme.setMode).toHaveBeenCalledWith('light') // 恢复原 mode
    expect(kv.has(PREV_MODE_KEY)).toBe(false)                  // 键清除
    expect(__state.mode).toBe('light')
    expect(ProtechTheme.setDensity).not.toHaveBeenCalled()     // t1 无建议密度
  })

  it('离开 t14 到 t13（非暗随动但有建议密度）：恢复 prevMode + 随动密度', () => {
    __state.mode = 'light'
    applyTheme('t14')
    ProtechTheme.setMode.mockClear()
    ProtechTheme.setDensity.mockClear()

    applyTheme('t13')

    expect(ProtechTheme.setMode).toHaveBeenCalledWith('light')
    expect(ProtechTheme.setDensity).toHaveBeenCalledWith('comfortable')
    expect(kv.has(PREV_MODE_KEY)).toBe(false)
  })

  it('离开 t14 但无记忆（键已被外部清掉）：不调 setMode，仍清键不炸', () => {
    __state.theme = 't14'
    __state.mode = 'dark' // 直接置身 t14，无 prevMode 记忆

    applyTheme('t1')

    expect(ProtechTheme.setMode).not.toHaveBeenCalled() // 无记忆不乱设 mode
    expect(kv.has(PREV_MODE_KEY)).toBe(false)
    expect(ProtechTheme.setTheme).toHaveBeenLastCalledWith('t1', { defer: 120 })
  })

  it('离开后再进入：记住的是恢复后的当前 mode，而非上一次记忆', () => {
    applyTheme('t14')   // 存 light
    applyTheme('t1')    // 离开：恢复 light，清键
    applyMode('dark')   // 用户此后显式切暗
    ProtechTheme.setMode.mockClear()

    applyTheme('t14')   // 再进入

    expect(kv.get(PREV_MODE_KEY)).toBe('dark') // 记当前值，不用旧记忆
    expect(ProtechTheme.setMode).toHaveBeenCalledWith('dark')
  })

  it('非随动主题互切（t1→t2）：不随动 mode、不写不清侧门键', () => {
    __state.mode = 'dark'

    applyTheme('t2')

    expect(ProtechTheme.setMode).not.toHaveBeenCalled()
    expect(kv.has(PREV_MODE_KEY)).toBe(false)
    expect(ProtechTheme.setTheme).toHaveBeenLastCalledWith('t2', { defer: 120 })
  })
})

describe('用户显式 applyMode：显式优先，记忆立即清除', () => {
  it('进入 t14 后显式 applyMode：mode 生效 + 侧门键清除', () => {
    __state.mode = 'light' // 前置：beforeEach 默认 system，而 73 行用例已锁定“system 原样记住、不做 light 归一”，本用例意图是验证“light 被记住后显式设置即清”
    applyTheme('t14') // 存 light
    expect(kv.get(PREV_MODE_KEY)).toBe('light')

    applyMode('system')

    expect(ProtechTheme.setMode).toHaveBeenLastCalledWith('system')
    expect(kv.has(PREV_MODE_KEY)).toBe(false)
  })

  it('显式设置后离开 t14：无记忆可恢复，不再改 mode', () => {
    __state.mode = 'light'
    applyTheme('t14')
    applyMode('dark') // 用户在 t14 内显式切暗（记忆已清）
    ProtechTheme.setMode.mockClear()

    applyTheme('t1')

    expect(ProtechTheme.setMode).not.toHaveBeenCalled() // 显式设置优先，不回滚
    expect(__state.mode).toBe('dark')
  })
})

describe('R42：偏好回放不清随动记忆（保存 → fetchMe 回放的链路）', () => {
  it('进入 t14 后以 explicit=false 回放已存 mode：mode 生效、侧门键保留', () => {
    __state.theme = 't2'
    __state.mode = 'light'
    applyTheme('t14')            // 进入随动主题：记下用户原 mode=light

    applyMode('dark', false)     // 模拟 store.fetchMe 回放服务端偏好 {theme:t14, mode:dark}

    expect(ProtechTheme.setMode).toHaveBeenLastCalledWith('dark')
    expect(kv.get(PREV_MODE_KEY)).toBe('light')
  })

  it('回放后离开 t14：仍能恢复用户原 mode', () => {
    __state.theme = 't2'
    __state.mode = 'light'
    applyTheme('t14')
    applyMode('dark', false)

    applyTheme('t2')

    expect(ProtechTheme.setMode).toHaveBeenLastCalledWith('light')
    expect(kv.has(PREV_MODE_KEY)).toBe(false)
  })

  it('不传 explicit 仍按显式处理（既有调用点语义不变）：记忆清除', () => {
    __state.theme = 't2'
    __state.mode = 'light'
    applyTheme('t14')

    applyMode('dark')

    expect(kv.has(PREV_MODE_KEY)).toBe(false)
  })
})

describe('resetLocalTheme：清偏好键 + 回默认三元（t21/system/standard）', () => {
  it('从 t14/dark/compact 重置：偏好三元键与随动记忆全部清除', () => {
    __state.theme = 't14'
    __state.mode = 'dark'
    __state.density = 'compact'
    kv.set(PREF_KEY, '{"theme":"t14","mode":"dark","density":"compact"}')
    kv.set(PREV_MODE_KEY, 'light')

    resetLocalTheme()

    expect(kv.has(PREF_KEY)).toBe(false)        // 偏好三元键清除
    expect(kv.has(PREV_MODE_KEY)).toBe(false)   // 随动记忆清除
    expect(ProtechTheme.setTheme).toHaveBeenLastCalledWith('t21', { defer: 120 })
    expect(ProtechTheme.setDensity).toHaveBeenLastCalledWith('standard')
    expect(ProtechTheme.setMode).toHaveBeenLastCalledWith('system') // 默认三元 mode
    expect(__state.theme).toBe('t21')
    expect(__state.mode).toBe('system')
    expect(__state.density).toBe('standard')
  })

  it('传自定义 defaultTheme：随动三元同效，仅默认主题不同', () => {
    __state.theme = 't14'
    __state.mode = 'dark'

    resetLocalTheme('t9')

    expect(ProtechTheme.setTheme).toHaveBeenLastCalledWith('t9', { defer: 120 })
    expect(ProtechTheme.setMode).toHaveBeenLastCalledWith('system')
    expect(ProtechTheme.setDensity).toHaveBeenLastCalledWith('standard')
  })
})

describe('鲁棒性与静态导出', () => {
  it('无痕模式 localStorage 抛错：prevModeStore 静默吞错，随动切换不炸', () => {
    vi.stubGlobal('localStorage', {
      getItem: () => { throw new Error('SecurityError') },
      setItem: () => { throw new Error('SecurityError') },
      removeItem: () => { throw new Error('SecurityError') }
    })

    expect(() => applyTheme('t14')).not.toThrow()
    expect(ProtechTheme.setMode).toHaveBeenLastCalledWith('dark') // 随动仍生效
    expect(() => applyMode('light')).not.toThrow()
    expect(() => resetLocalTheme()).not.toThrow()
  })

  it('applyDensity 透传引擎；currentTheme 读引擎 get', () => {
    applyDensity('comfortable')
    expect(ProtechTheme.setDensity).toHaveBeenCalledWith('comfortable')

    __state.theme = 't14'
    expect(currentTheme()).toBe('t14')
  })

  it('THEMES/MODES/DENSITIES：21 套主题元数据齐全（14 基础 + 6 品牌风格 + 1 新版默认，tokens.json 唯一来源）', () => {
    expect(THEMES.map(t => t.key)).toEqual(tokens.themes.map(t => t.key))
    expect(THEMES).toHaveLength(21)
    const t14 = THEMES.find(t => t.key === 't14')
    expect(t14.name).toBe('玄青驾驶舱')
    expect(t14.p500).toBe('#22B8A2')
    expect(t14.p800).toBe('#072F33')
    expect(MODES.map(m => m.key)).toEqual(['light', 'dark', 'system'])
    expect(DENSITIES.map(d => d.key)).toEqual(['standard', 'comfortable', 'compact'])
  })

  it('R42 品牌风格单独成组：外观面板分两区，基础 14 套的 group 不受影响', () => {
    expect(THEMES.filter(t => t.group === 'brand').map(t => t.key)).toEqual(['t15', 't16', 't17', 't18', 't19', 't20'])
    expect(THEMES.filter(t => t.group === 'base')).toHaveLength(14)
    // R43：新版默认主题单独成组，外观面板置顶展示；不走 brand（无取值说明卡）也不混入基础 14 套
    expect(THEMES.filter(t => t.group === 'next').map(t => t.key)).toEqual(['t21'])
    // 每套品牌主题都带取值说明（原值/派生清单）与亮暗两面的预览色，供面板缩略图与悬停说明使用
    for (const t of THEMES.filter(x => x.group === 'brand')) {
      expect(t.note.length).toBeGreaterThan(20)
      expect(t.light).toEqual(expect.objectContaining({ bg: expect.stringMatching(/^#/), btn: expect.stringMatching(/^#/) }))
      expect(t.dark).toEqual(expect.objectContaining({ bg: expect.stringMatching(/^#/), btn: expect.stringMatching(/^#/) }))
    }
  })

  it('R42 暗态主色阶（dark-pri）：Vercel 亮态主色是墨黑、暗态换链接蓝；无 dark-pri 的主题两态同色', () => {
    const t16 = THEMES.find(t => t.key === 't16')
    expect(t16.p500).toBe('#171717')
    expect(t16.darkPri).toBe('#0070F3')
    const t1 = THEMES.find(t => t.key === 't1')
    expect(t1.darkPri).toBe(t1.p500)
  })

  it('R42 品牌随动：进 t15 Linear 随动 dark（规范只记录了暗色面）', () => {
    applyTheme('t15')
    expect(ProtechTheme.setTheme).toHaveBeenCalledWith('t15', { defer: 120 })
    expect(ProtechTheme.setMode).toHaveBeenCalledWith('dark')
    expect(ProtechTheme.setDensity).not.toHaveBeenCalled() // Linear 不随动密度
  })

  it('R42 品牌随动：进 t18 IBM 随动紧凑密度，明暗不动', () => {
    applyTheme('t18')
    expect(ProtechTheme.setDensity).toHaveBeenCalledWith('compact')
    expect(ProtechTheme.setMode).not.toHaveBeenCalled()
  })

  it('R42 品牌随动：t16 Vercel 无建议，明暗密度都不动', () => {
    applyTheme('t16')
    expect(ProtechTheme.setMode).not.toHaveBeenCalled()
    expect(ProtechTheme.setDensity).not.toHaveBeenCalled()
  })
})
