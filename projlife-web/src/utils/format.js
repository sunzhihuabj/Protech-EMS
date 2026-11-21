/**
 * 统一展示格式化（UID-03 §四 · 数字与日期口径）：
 * 全站日期一律 "YYYY-MM-DD HH:mm"（列表内短格式 "MM-DD HH:mm"）、金额一律千分位两位小数。
 * 修复此前 5 种日期写法并存、金额双轨（PtTable 千分位 vs 详情页原样输出）的漂移。
 */

/** 金额：千分位 + 两位小数；空值/非数返回 '—'（与 PtMetric 分母 0 口径一致） */
export function fmtAmount(v) {
  const n = Number(v)
  if (v === null || v === undefined || v === '' || Number.isNaN(n)) return '—'
  return n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

/** 带 ¥ 前缀的金额 */
export function fmtMoney(v) {
  const a = fmtAmount(v)
  return a === '—' ? a : `¥${a}`
}

/** ISO/时间戳 → 'YYYY-MM-DD HH:mm'；空值返回 '—' */
export function fmtDateTime(v) {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return String(v)
  const p = n => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

/** 列表内短格式 'MM-DD HH:mm' */
export function fmtShort(v) {
  const s = fmtDateTime(v)
  return s === '—' ? s : s.slice(5, 16)
}

/** 纯日期 'YYYY-MM-DD' */
export function fmtDate(v) {
  const s = fmtDateTime(v)
  return s === '—' ? s : s.slice(0, 10)
}

export default { fmtAmount, fmtMoney, fmtDateTime, fmtShort, fmtDate }
