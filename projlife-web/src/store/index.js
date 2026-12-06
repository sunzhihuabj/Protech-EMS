/**
 * 全局状态：登录用户、权限、菜单、主题（S0-14/S0-17）。
 */
import Vue from 'vue'
import Vuex from 'vuex'
import router from '@/router'
import http from '@/api/request'
import { applyTheme, resetLocalTheme, applyMode, applyDensity } from '@/theme/theme'

Vue.use(Vuex)

export default new Vuex.Store({
  state: {
    token: localStorage.getItem('pl_token') || '',
    user: null,
    permissions: [],
    menus: [],
    defaultTheme: 't21',            // R43：新版默认主题（与系统参数 app.theme.default / 引擎 DEFAULTS 同值）
    unread: 0
  },
  getters: {
    isLoggedIn: s => !!s.token,
    hasPermission: s => code => s.permissions.includes(code)
  },
  mutations: {
    SET_TOKEN(state, token) {
      state.token = token
      if (token) {
        localStorage.setItem('pl_token', token)
      } else {
        localStorage.removeItem('pl_token')
      }
    },
    SET_ME(state, me) {
      state.user = me
      state.permissions = me.permissions || []
      state.menus = me.menus || []
      state.defaultTheme = me.defaultTheme || 't21'
    },
    SET_UNREAD(state, count) {
      state.unread = Number(count) || 0   // 接口可能给字符串 "0"，转数值后 0 才能触发角标隐藏
    },
    SET_DEFAULT_THEME(state, theme) {
      state.defaultTheme = theme
    }
  },
  actions: {
    async login({ commit }, form) {
      const body = await http.post('/auth/login', form)
      const data = body.data
      commit('SET_TOKEN', data.accessToken)
      localStorage.setItem('pl_refresh_token', data.refreshToken)
      return data
    },
    async fetchMe({ commit, state }) {
      const body = await http.get('/auth/me')
      commit('SET_ME', body.data)
      // 有效主题 = 个人偏好 → 系统默认（03 册 §6A.1 覆盖规则）
      const raw = (state.user && state.user.themeCode) || state.defaultTheme
      // R21 P0-2.3：JSON 三元 → 主题+明暗+密度逐项恢复（保存值优先于主题随动建议）
      if (raw && raw.startsWith('{')) {
        try {
          const pref = JSON.parse(raw)
          applyTheme(pref.theme, false)
          // 回放已保存的偏好不算用户显式设置明暗：不清"进入暗色随动主题前的原 mode"记忆（theme.js applyMode）
          if (pref.mode) applyMode(pref.mode, false)
          if (pref.density) applyDensity(pref.density)
        } catch (e) { /* 损坏偏好回落默认 */ }
      } else {
        const effective = raw || state.defaultTheme
        applyTheme(effective, false)
      }
      try {
        const unread = await http.get('/notifications/summary')
        commit('SET_UNREAD', (unread.data && unread.data.unread) || 0)
      } catch (e) { /* 未读数失败不阻塞 */ }
      return body.data
    },
    async saveTheme({ dispatch }, pref) {
      // R21 P0-2.3：pref = 纯主题键（旧口径）或 { themeCode, mode, density } 三元 → JSON 持久化（多端一致）
      let themeCode = pref || ''
      if (pref && typeof pref === 'object') {
        const t = pref.themeCode || ''
        themeCode = t
        if (t) {
          themeCode = JSON.stringify({
            theme: t,
            mode: pref.mode || 'light',
            density: pref.density || 'default'
          })
        }
      }
      await http.put('/auth/me/theme', { themeCode })
      await dispatch('fetchMe')
    },
    resetTheme({ state, dispatch }) {
      resetLocalTheme(state.defaultTheme)
      return dispatch('saveTheme', '')
    },
    async logout({ commit }) {
      try {
        await http.post('/auth/logout')
      } catch (e) { /* 已失效也继续清理 */ }
      commit('SET_TOKEN', '')
      router.push('/login')
    },
    forceLogout({ commit }) {
      commit('SET_TOKEN', '')
      if (router.currentRoute.name !== 'login') {
        router.push('/login')
      }
    }
  }
})
