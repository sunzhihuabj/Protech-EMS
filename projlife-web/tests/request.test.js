/**
 * D3 前端第一测：请求层契约（对齐 src/api/request.js 真实行为）。
 * 覆盖：token 注入 / X-Client 头 / body 解包 / code≠0 拒绝 / 422 硬卡点 / 401 静默刷新（含刷新失败跳登录）。
 * 实现方式：不 mock axios，直接给实例与裸 axios 挂自定义 adapter（axios 1.x 支持 function adapter），
 * 在 adapter 层伪造响应/错误（含 error.response/.config），走真实拦截器链路。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import axios from 'axios'

vi.mock('element-ui', () => ({
  Message: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
  MessageBox: { alert: vi.fn(() => Promise.resolve()), confirm: vi.fn(() => Promise.resolve()) }
}))

vi.mock('@/store', () => ({
  // commit('SET_TOKEN', v) 必须真写 stub localStorage——401 刷新后请求拦截器会重读 pl_token
  // 覆盖 Authorization 头（R32 诊断：mock commit 为 no-op 时拦截器覆盖回旧 token，测试假失败）
  default: {
    dispatch: vi.fn(),
    state: {},
    getters: {},
    commit: vi.fn((type, value) => {
      if (type === 'SET_TOKEN') {
        if (value) {
          global.localStorage.setItem('pl_token', value)
        } else {
          global.localStorage.removeItem('pl_token')
        }
      }
      if (type === 'FORCE_LOGOUT') {
        global.localStorage.removeItem('pl_token')
        global.localStorage.removeItem('pl_refresh_token')
      }
    })
  }
}))

import http, { showError } from '@/api/request'
import { Message, MessageBox } from 'element-ui'
import store from '@/store'

/** 组一个 axios 1.x 的成功 response 对象（adapter 自行决定 settle，不走 validateStatus） */
function ok(data, config) {
  return { data, status: 200, statusText: 'OK', headers: {}, config }
}

/** 组一个带 response/.config 的失败 rejection（错误拦截器依赖这两者） */
function fail(config, status, body) {
  const err = new Error(`Request failed with status code ${status}`)
  err.config = config
  err.response = { data: body, status, statusText: String(status), headers: {}, config }
  return Promise.reject(err)
}

/** 无 response 的网络级错误（refresh 单飞失败场景） */
function netFail(config) {
  const err = new Error('network down')
  err.config = config
  return Promise.reject(err)
}

let kv // localStorage 桩的后备存储
let calls // adapter 收到的请求配置（按序）
let respond // 每个用例自定义的路由行为

beforeEach(() => {
  vi.clearAllMocks()
  kv = new Map()
  vi.stubGlobal('localStorage', {
    getItem: k => (kv.has(k) ? kv.get(k) : null),
    setItem: (k, v) => { kv.set(k, String(v)) },
    removeItem: k => { kv.delete(k) },
    clear: () => kv.clear()
  })
  calls = []
  respond = () => Promise.resolve(ok({ code: 0, data: {} }, null))
  const adapter = config => {
    calls.push(config)
    return respond(config)
  }
  // http 实例与裸 axios（refresh 单飞用）都要挂，二者 defaults 在 create 时已快照、互不影响
  http.defaults.adapter = adapter
  axios.defaults.adapter = adapter
})

describe('请求层（src/api/request.js）', () => {
  it('token 注入：有 pl_token 时请求头带 Bearer Authorization', async () => {
    kv.set('pl_token', 'TOKEN-ABC')
    await http.get('/users')
    expect(calls).toHaveLength(1)
    expect(calls[0].headers.Authorization).toBe('Bearer TOKEN-ABC')
  })

  it('X-Client 头：无 token 也固定 web（BR-08 端标识）', async () => {
    await http.get('/users')
    expect(calls[0].headers['X-Client']).toBe('web')
    expect(calls[0].headers.Authorization).toBeUndefined()
  })

  it('body 解包：code=0 时直接返回响应体（不是 axios response）', async () => {
    respond = config => Promise.resolve(ok({ code: 0, message: 'ok', data: { id: 7, list: ['a'] } }, config))
    const res = await http.get('/users')
    expect(res.code).toBe(0)
    expect(res.data.id).toBe(7)
    expect(res.data.list).toEqual(['a'])
    // 解包证据：外层 axios response 的 status/statusText 不应泄漏
    expect(res.status).toBeUndefined()
    expect(res.statusText).toBeUndefined()
  })

  it('code≠0 拒绝：HTTP 200 但业务失败时 reject 携带 err.code/err.message', async () => {
    respond = config => Promise.resolve(ok({ code: 1002, message: '无权限', data: null }, config))
    await expect(http.get('/users')).rejects.toMatchObject({ code: 1002, message: '无权限' })
  })

  it('422 硬卡点：err.code=5001 且 showError 走 MessageBox.alert 弹引导语', async () => {
    respond = config => fail(config, 422, {
      code: 5001,
      message: '操作被阻断',
      data: { blockCode: 'BR-PROJECT-DEL', suggestion: '请先解除项目关联再删除' }
    })
    const err = await http.get('/users').catch(e => e)
    expect(err.code).toBe(5001)
    expect(err.message).toBe('操作被阻断')
    expect(err.data.blockCode).toBe('BR-PROJECT-DEL')
    expect(err.data.suggestion).toBe('请先解除项目关联再删除')

    showError(err)
    expect(MessageBox.alert).toHaveBeenCalledTimes(1)
    expect(MessageBox.alert.mock.calls[0][0]).toBe('请先解除项目关联再删除')
    expect(MessageBox.alert.mock.calls[0][1]).toBe('操作被阻断（BR-PROJECT-DEL）')
    expect(Message.error).not.toHaveBeenCalled()
  })

  it('401 静默刷新：单飞 refresh 换新 token 后重试原请求；refresh 失败才 forceLogout', async () => {
    // —— 阶段 1：refresh 成功 → 重试原请求（表单不丢、不跳登录）——
    kv.set('pl_token', 'OLD-TOKEN')
    kv.set('pl_refresh_token', 'REFRESH-OLD')
    respond = config => {
      if (config.url === '/api/v1/auth/refresh') {
        return Promise.resolve(ok({ code: 0, data: { accessToken: 'NEW-TOKEN', refreshToken: 'REFRESH-NEW' } }, config))
      }
      if (config.url === '/users' && !config.__retried) {
        return fail(config, 401, { code: 2001, message: '未登录' })
      }
      return Promise.resolve(ok({ code: 0, data: { hello: 'retried' } }, config))
    }

    const res = await http.get('/users')
    // 原请求 → refresh → 重试，共 3 次经过 adapter
    expect(calls).toHaveLength(3)
    expect(calls[1].url).toBe('/api/v1/auth/refresh')
    expect(calls[1].method).toBe('post')
    expect(JSON.parse(calls[1].data)).toEqual({ refreshToken: 'REFRESH-OLD' })
    expect(calls[2].url).toBe('/users')
    expect(calls[2].headers.get ? calls[2].headers.get('Authorization') : calls[2].headers.Authorization).toBe('Bearer NEW-TOKEN')
    expect(res.data.hello).toBe('retried')
    // 新 token 落 store 与本地缓存；不触发登出
    expect(store.commit).toHaveBeenCalledWith('SET_TOKEN', 'NEW-TOKEN')
    expect(kv.get('pl_refresh_token')).toBe('REFRESH-NEW')
    expect(store.dispatch).not.toHaveBeenCalledWith('forceLogout')
    expect(Message.error).not.toHaveBeenCalled()

    // —— 阶段 2：refresh 失败（无 refresh token）→ forceLogout + 提示 + 拒绝 2001 ——
    vi.clearAllMocks()
    calls = []
    kv.set('pl_token', 'OLD-TOKEN')
    kv.delete('pl_refresh_token')
    respond = config => fail(config, 401, { code: 2001, message: '未登录' })

    const err = await http.get('/users').catch(e => e)
    expect(store.dispatch).toHaveBeenCalledWith('forceLogout')
    expect(Message.error).toHaveBeenCalledWith('登录已过期，请重新登录')
    expect(err.code).toBe(2001)
    expect(err.message).toBe('未登录')
    expect(calls).toHaveLength(1) // 未发起 refresh，也未重试
  })
})
