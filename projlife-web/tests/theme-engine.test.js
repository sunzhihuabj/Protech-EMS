/**
 * R42 主题引擎 × tokens.json 一致性（真引擎，不 mock）。
 *
 * 为什么要单独一个文件：theme.test.js 把 @/theme/index 整体 mock 掉了（那边测的是 theme.js 的
 * 随动记忆语义）。这里要验的是另一件事——引擎 TABLE 的主题键集合必须等于 tokens.json 的主题键集合：
 * hasTheme 以 TABLE 为准，少一行 = 该主题被 setTheme 静默拒绝（空操作、不报错，页面"点了没反应"）。
 * t13/t14、t15-t20 两次扩主题都是手工往 TABLE 加行，这把锁就是防下次漏行。
 *
 * 引擎本身是 UMD/IIFE（无依赖、环境访问全部懒解析），node 下可以直接 import：
 * 导出挂在 globalThis.ProtechTheme 与 module.exports 上，元数据走公开的 THEMES。
 * 运行：npx vitest run tests/theme-engine.test.js
 */
import { describe, it, expect } from 'vitest'
import tokens from '../src/theme/tokens.json'
import '../src/theme/protech-theme.js'

const engine = globalThis.ProtechTheme
const meta = key => engine.THEMES.find(t => t.key === key)

describe('主题引擎 × tokens.json', () => {
  const keys = tokens.themes.map(t => t.key)

  it('引擎可在 node 下真载（公开 API 齐全）', () => {
    expect(engine).toBeTruthy()
    for (const fn of ['get', 'setTheme', 'setMode', 'setDensity', 'subscribe', 'apply']) {
      expect(typeof engine[fn]).toBe('function')
    }
    expect(Array.isArray(engine.THEMES)).toBe(true)
  })

  it('引擎 TABLE 覆盖 tokens.json 的全部主题键，且没有多余键', () => {
    expect(engine.THEMES.map(t => t.key)).toEqual(keys)
  })

  it('每个主题键都在 TABLE 里；越界键 setTheme 是空操作、状态与元数据都留在默认主题', () => {
    for (const key of keys) {
      expect(meta(key)).toBeTruthy()
    }
    for (const bad of ['t22', 't0', 't1;drop', '', null, undefined]) {
      const before = engine.get().theme
      engine.setTheme(bad)
      expect(engine.get().theme).toBe(before)
      expect(engine.get().themeMeta.key).toBe(before)
    }
  })

  it('名称 / 档位 / 主色 / 暗面逐套与 tokens.json 一致', () => {
    for (const t of tokens.themes) {
      const m = meta(t.key)
      expect(m.name).toBe(t.name)
      expect(m.grade).toBe(t.grade)
      expect(m.p500.toUpperCase()).toBe(t.pri['500'].toUpperCase())
      expect(m.p600.toUpperCase()).toBe(t.pri['600'].toUpperCase())
      expect(m.p800.toUpperCase()).toBe(t.pri['800'].toUpperCase())
      expect(m.darkSurface.toUpperCase()).toBe(t.dark.surface.toUpperCase())
    }
  })

  it('品牌主题：暗态主色文本（dark-pri 的 --pri-text）与 tokens.json 同色，且对暗面实测 ≥ 4.5', () => {
    // 引擎对 t1-t14 的推断是"有彩取 pri-300 / 无彩取 pri-200"，品牌主题暗态主色阶可能不同，
    // 由 TABLE 的 dpt 给出实际值——这里核对它与 tokens.json 暗态 --pri-text 是同一个色
    for (const t of tokens.themes.filter(x => x.group === 'brand')) {
      const m = meta(t.key)
      expect(m.darkPriText.toUpperCase()).toBe(t.dark['pri-text'].toUpperCase())
      expect(m.darkPriTextContrast).toBeGreaterThanOrEqual(4.5)
      expect(m.cDark).toBeGreaterThanOrEqual(3.0)
    }
  })

  it('无彩主题的色相标注不再写死"金"：Vercel / Retool 标的是各自的强调色', () => {
    expect(meta('t7').hueLabel).toBe('无彩色 + 金 H40')      // 既有输出不变
    expect(meta('t11').hueLabel).toBe('无彩色 H0')            // 既有输出不变
    expect(meta('t7').hueUsable).toBe(false)
    expect(meta('t16').hueUsable).toBe(false)
    expect(meta('t16').hueLabel).toBe('无彩色 + 链接蓝 H212')
    expect(meta('t20').hueLabel).toBe('无彩色 + 发送蓝 H212')
    expect(meta('t15').hueLabel).toBe('H234')
    expect(meta('t15').hueUsable).toBe(true)
  })

  it('新版默认主题（R43）：引擎默认键 t21 已注册，暗态主色文本与 tokens.json 同色且对暗面实测 ≥ 4.5', () => {
    expect(engine.DEFAULTS.theme).toBe('t21')
    const m = meta('t21')
    expect(m.name).toBe('岩蓝')
    const t21 = tokens.themes.find(t => t.key === 't21')
    expect(m.darkPriText.toUpperCase()).toBe(t21.dark['pri-text'].toUpperCase())
    expect(m.darkPriTextContrast).toBeGreaterThanOrEqual(4.5)
    expect(m.cDark).toBeGreaterThanOrEqual(3.0)
    expect(m.hueLabel).toBe('H209')
  })

  it('setTheme 落到合法品牌键：状态与元数据同步切过去', () => {
    engine.setTheme('t17')
    expect(engine.get().theme).toBe('t17')
    expect(engine.get().themeMeta.name).toBe('Stripe 柔紫')
    engine.reset && engine.reset()
  })
})
