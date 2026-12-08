import { describe, it, expect, beforeEach, vi } from 'vitest'
import { loadRedPref, saveRedPref, defaultRedPref, severityRank, SEVERITY_META, RED_PREF_KEY }
  from '@/views/kb/redlight-prefs'

/** window/localStorage 桩：内存字典模拟（vitest 默认 node 环境无 window） */
function stubStorage() {
  const store = new Map()
  vi.stubGlobal('window', {
    localStorage: {
      getItem: k => (store.has(k) ? store.get(k) : null),
      setItem: (k, v) => { store.set(k, String(v)) },
      removeItem: k => { store.delete(k) }
    }
  })
  return store
}

describe('redlight-prefs：红灯预警界面偏好（R45）', () => {
  beforeEach(() => {
    stubStorage()
  })

  it('无存量偏好时返回缺省值（危急+高可见、按严重度、表格视图、标准密度）', () => {
    const pref = loadRedPref()
    expect(pref).toEqual(defaultRedPref())
    expect(pref.levels).toEqual(['CRITICAL', 'HIGH'])
    expect(pref.orderBy).toBe('severity')
    expect(pref.view).toBe('table')
    expect(pref.density).toBe('standard')
    expect(pref.mineOnly).toBe(false)
    expect(pref.showStats).toBe(true)
  })

  it('save→load 往返一致（自定义排序/维度/密度持久化）', () => {
    const custom = Object.assign(defaultRedPref(), {
      orderBy: 'promise', mineOnly: true, levels: ['CRITICAL'], view: 'cards', density: 'compact'
    })
    saveRedPref(custom)
    expect(loadRedPref()).toEqual(custom)
  })

  it('损坏 JSON 回退缺省（localStorage 可被手改）', () => {
    stubStorage().set(RED_PREF_KEY, '{broken json!!')
    expect(loadRedPref()).toEqual(defaultRedPref())
  })

  it('levels 非法档位被过滤，全非法时回退缺省', () => {
    stubStorage().set(RED_PREF_KEY, JSON.stringify({ levels: ['CRITICAL', 'BOGUS'] }))
    expect(loadRedPref().levels).toEqual(['CRITICAL'])
    stubStorage().set(RED_PREF_KEY, JSON.stringify({ levels: ['X', 'Y'] }))
    expect(loadRedPref().levels).toEqual(['CRITICAL', 'HIGH'])
  })

  it('severityRank 与后端同口径：CRITICAL < HIGH < MEDIUM', () => {
    expect(severityRank('CRITICAL')).toBeLessThan(severityRank('HIGH'))
    expect(severityRank('HIGH')).toBeLessThan(severityRank('MEDIUM'))
  })

  it('SEVERITY_META 三档元数据齐全（label/tag/图形色令牌）', () => {
    for (const key of ['CRITICAL', 'HIGH', 'MEDIUM']) {
      const meta = SEVERITY_META[key]
      expect(meta.label, key).toBeTruthy()
      expect(['danger', 'warning', 'info', 'success'].indexOf(meta.tag)).toBeGreaterThanOrEqual(0)
      expect(meta.color.startsWith('var(--')).toBe(true)
    }
  })
})
