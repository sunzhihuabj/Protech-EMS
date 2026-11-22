/**
 * 第二测（R36）：src/utils/format.js——金额/日期格式化全站唯一出口（04 规格 §6.1：
 * 金额/日期列必须 formatter 禁模板内联——本测试锁住唯一出口的行为契约）。
 * 纯函数零依赖，vitest 直跑。运行：npx vitest run tests/format.test.js
 */
import { describe, it, expect } from 'vitest'
import { fmtAmount, fmtMoney, fmtDateTime, fmtShort, fmtDate } from '../src/utils/format.js'

describe('utils/format.js（第二测：格式化唯一出口）', () => {
  it('fmtAmount：千分位 + 两位小数', () => {
    expect(fmtAmount(1234567.891)).toBe('1,234,567.89')
    expect(fmtAmount(0)).toBe('0.00')
    expect(fmtAmount(-500)).toBe('-500.00')
  })

  it('fmtAmount：空值/非数返回 —（A-06 空值口径）', () => {
    expect(fmtAmount(null)).toBe('—')
    expect(fmtAmount(undefined)).toBe('—')
    expect(fmtAmount('')).toBe('—')
    expect(fmtAmount('abc')).toBe('—')
  })

  it('fmtMoney：¥ 前缀 + 空值 —', () => {
    expect(fmtMoney(1234567.891)).toBe('¥1,234,567.89')
    expect(fmtMoney(null)).toBe('—')
  })

  it('fmtDateTime：ISO/时间戳 → YYYY-MM-DD HH:mm', () => {
    expect(fmtDateTime('2026-11-22T14:30:00')).toBe('2026-11-22 14:30')
    expect(fmtDateTime('2026-11-22 09:05:00')).toBe('2026-11-22 09:05')
    expect(fmtDateTime(null)).toBe('—')
  })

  it('fmtShort：列表短格式 MM-DD HH:mm', () => {
    expect(fmtShort('2026-11-22T14:30:00')).toBe('11-22 14:30')
    expect(fmtShort(null)).toBe('—')
  })

  it('fmtDate：纯日期 YYYY-MM-DD', () => {
    expect(fmtDate('2026-11-22T14:30:00')).toBe('2026-11-22')
    expect(fmtDate('2026-11-22')).toBe('2026-11-22')
  })

  it('fmtDateTime：无法解析的非日期字符串原样返回（不造假）', () => {
    expect(fmtDateTime('not-a-date')).toBe('not-a-date')
  })
})
