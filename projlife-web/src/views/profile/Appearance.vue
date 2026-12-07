<template>
  <div class="pl-page">
    <el-card shadow="never">
      <!-- R44：页面标题已由布局给出，卡头不再重复「外观设置」，只留口径说明 -->
      <div slot="header">
        <span class="muted">新版默认 {{ nextThemes.length }} 套 + 基础主题 {{ baseThemes.length }} 套 + 品牌风格 {{ brandThemes.length }} 套 × 亮/暗 = {{ themes.length * 2 }} 组（UID-00 D-UI-04）；
        切换即时生效无需保存；密度仅改表格行高（36/44/32，控件高不随密度变化 A-02）；不允许自定义色值</span>
      </div>

      <el-form label-width="45px" size="small" style="max-width: 460px">
        <el-form-item label="明暗">
          <el-radio-group :value="currentMode" @input="setMode">
            <el-radio-button v-for="m in modes" :key="m.key" :label="m.key">{{ m.name }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="密度">
          <el-radio-group :value="currentDensity" @input="setDensity">
            <el-radio-button v-for="d in densities" :key="d.key" :label="d.key">{{ d.name }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
      </el-form>

      <el-divider content-position="left">新版默认</el-divider>

      <div class="pl-theme-grid">
        <div v-for="t in nextThemes" :key="t.key" class="pl-theme-card"
             :class="{ 'is-active': t.key === effectiveTheme }"
             :style="t.key === effectiveTheme ? { borderColor: activeColor(t) } : {}" @click="choose(t)">
          <div class="pl-brand-swatch">
            <div class="pl-brand-half" :style="halfStyle(t.light, t)">
              <i class="ln ln-title" :style="{ background: t.light.ink }"></i>
              <i class="ln" :style="{ background: t.light.ink3 }"></i>
              <i class="ln" :style="{ background: t.light.ink3 }"></i>
              <b class="btn" :style="{ background: t.light.btn, color: t.light.btnInk, borderRadius: btnRadius(t) }"></b>
            </div>
            <div class="pl-brand-half" :style="halfStyle(t.dark, t)">
              <i class="ln ln-title" :style="{ background: t.dark.ink }"></i>
              <i class="ln" :style="{ background: t.dark.ink3 }"></i>
              <i class="ln" :style="{ background: t.dark.ink3 }"></i>
              <b class="btn" :style="{ background: t.dark.btn, color: t.dark.btnInk, borderRadius: btnRadius(t) }"></b>
            </div>
          </div>
          <div>
            <span class="pl-theme-name">{{ t.name }}</span>
            <span class="pl-theme-grade">默认 · {{ t.key }}</span>
          </div>
          <el-tooltip placement="bottom" :open-delay="300">
            <div slot="content" class="pl-brand-note">{{ t.note }}</div>
            <p class="pl-brand-hint">取值说明</p>
          </el-tooltip>
        </div>
      </div>
      <p class="muted" style="margin: 4px 0 0">
        新版控制台界面的默认外观（亮/暗）：点击上方卡片即回到新版默认配色；「清除个人偏好（跟随默认）」同样回到这一套。
        原有 14 套基础主题与 6 套品牌风格仍可在下方选用，功能不变。
      </p>

      <el-divider content-position="left">基础主题</el-divider>

      <div class="pl-theme-grid">
        <div v-for="t in baseThemes" :key="t.key" class="pl-theme-card"
             :class="{ 'is-active': t.key === effectiveTheme }"
             :style="t.key === effectiveTheme ? { borderColor: t.p500 } : {}" @click="choose(t)">
          <div class="pl-theme-swatch" :style="{ background: `linear-gradient(135deg, ${t.p500}, ${t.p800})` }"></div>
          <div>
            <span class="pl-theme-name">{{ t.name }}</span>
            <span class="pl-theme-grade">{{ t.grade }} · {{ t.key }}</span>
          </div>
        </div>
      </div>

      <el-divider content-position="left">品牌风格</el-divider>

      <div class="pl-theme-grid">
        <div v-for="t in brandThemes" :key="t.key" class="pl-theme-card"
             :class="{ 'is-active': t.key === effectiveTheme }"
             :style="t.key === effectiveTheme ? { borderColor: activeColor(t) } : {}" @click="choose(t)">
          <!-- 亮/暗各一张缩略图：面底 + 标题线 + 两行正文线 + 主按钮，色值全部来自 tokens.json -->
          <div class="pl-brand-swatch">
            <div class="pl-brand-half" :style="halfStyle(t.light, t)">
              <i class="ln ln-title" :style="{ background: t.light.ink }"></i>
              <i class="ln" :style="{ background: t.light.ink3 }"></i>
              <i class="ln" :style="{ background: t.light.ink3 }"></i>
              <b class="btn" :style="{ background: t.light.btn, color: t.light.btnInk, borderRadius: btnRadius(t) }"></b>
            </div>
            <div class="pl-brand-half" :style="halfStyle(t.dark, t)">
              <i class="ln ln-title" :style="{ background: t.dark.ink }"></i>
              <i class="ln" :style="{ background: t.dark.ink3 }"></i>
              <i class="ln" :style="{ background: t.dark.ink3 }"></i>
              <b class="btn" :style="{ background: t.dark.btn, color: t.dark.btnInk, borderRadius: btnRadius(t) }"></b>
            </div>
          </div>
          <div>
            <span class="pl-theme-name">{{ t.name }}</span>
            <span class="pl-theme-grade">{{ t.grade }} · {{ t.key }}</span>
          </div>
          <el-tooltip placement="bottom" :open-delay="300">
            <div slot="content" class="pl-brand-note">{{ t.note }}</div>
            <p class="pl-brand-hint">取值说明</p>
          </el-tooltip>
        </div>
      </div>
      <p class="muted" style="margin: 4px 0 0">
        品牌风格借鉴公开品牌设计语言（awesome-design-md 收录的社区解读，非官方规范）：只用其配色、圆角与字体栈，
        不含商标、Logo 与专有字体。规范未记录的亮/暗面与主色阶缺档，由品牌自身色板派生——鼠标悬停「取值说明」可查看每套的原值与派生清单。
      </p>

      <div style="margin-top: 16px">
        <el-button size="small" @click="followDefault">清除个人偏好（跟随默认）</el-button>
      </div>
      <p class="muted" style="margin-top: 12px">
        档位说明：推荐/可用/实验/反例为视觉风险标注，全部 {{ themes.length }} 套均可选用（{{ themes.length * 2 }} 组对比度由 uid-acceptance 逐组实测达标，UID-01 §一.4）。
        会议/大屏模式下主题切换锁定（UID-02 §四）。
      </p>
    </el-card>
  </div>
</template>

<script>
import { THEMES, MODES, DENSITIES, applyTheme, applyMode, applyDensity } from '@/theme/theme'
import { showError } from '@/api/request'

export default {
  name: 'Appearance',
  data() {
    return {
      themes: THEMES,
      modes: MODES,
      densities: DENSITIES,
      currentMode: 'system',
      currentDensity: 'standard'
    }
  },
  computed: {
    defaultTheme() {
      return this.$store.state.defaultTheme || 't21'
    },
    /** R43：新版默认主题单独成组，面板置顶；其余主题的原有分组不变 */
    nextThemes() {
      return this.themes.filter(t => t.group === 'next')
    },
    baseThemes() {
      return this.themes.filter(t => t.group !== 'brand' && t.group !== 'next')
    },
    brandThemes() {
      return this.themes.filter(t => t.group === 'brand')
    },
    effectiveTheme() {
      // R42：服务端保存的是偏好 JSON 三元（store.saveTheme），直接拿它和 t.key 比永远不相等——
      // 存过一次主题后"当前主题"高亮就丢了。这里按 store.fetchMe 同一口径解出主题键。
      return this.themeKeyOf((this.$store.state.user && this.$store.state.user.themeCode) || this.defaultTheme)
    }
  },
  mounted() {
    this.syncFromDom()
  },
  methods: {
    /** 从 DOM 读引擎落在 <html> 上的真实态（防闪脚本 + 引擎收口，不本地猜测） */
    syncFromDom() {
      try {
        const h = document.documentElement
        this.currentMode = h.getAttribute('data-mode') || 'light'
        this.currentDensity = h.getAttribute('data-density') || 'standard'
      } catch (e) { /* 缺省 */ }
    },
    themeKeyOf(raw) {
      if (raw && String(raw).startsWith('{')) {
        try {
          return JSON.parse(raw).theme || this.defaultTheme
        } catch (e) {
          return this.defaultTheme
        }
      }
      return raw || this.defaultTheme
    },
    halfStyle(m, t) {
      const r = t.shape['r-3']
      return { background: m.bg, borderColor: m.line, borderRadius: r == null ? '' : r + 'px' }
    },
    /** 缩略图里主按钮的圆角：与桥接层同口径（btn-radius，缺省回落 r-2，再缺省 4px） */
    btnRadius(t) {
      const r = t.shape['btn-radius'] != null ? t.shape['btn-radius'] : (t.shape['r-2'] != null ? t.shape['r-2'] : 4)
      return r + 'px'
    },
    /** 品牌卡片的选中描边：按当前页面的明暗取该模式下的主色（Vercel/Retool 的亮态主色是墨黑，暗面页上看不见） */
    activeColor(t) {
      return this.currentMode === 'dark' ? t.darkPri : t.p500
    },
    choose(theme) {
      // 即时生效（无「保存」按钮）+ 服务端持久化（多端一致，FR-SYS-19 R2）
      applyTheme(theme.key)
      // 主题随动建议可能刚改了明暗/密度（引擎是同步写 <html> 的）：以真实态回填单选钮并按它持久化。
      // 不回填的话，单选钮停在旧值、服务端也存下旧值，下次登录"暗色优先/紧凑"就丢了。
      this.syncFromDom()
      this.$store.dispatch('saveTheme', {
        themeCode: theme.key, mode: this.currentMode, density: this.currentDensity
      }).catch(showError)
    },
    setMode(mode) {
      applyMode(mode)
      this.currentMode = mode
      // R21 P0-2.3：明暗随账号漫游（三元 JSON）
      this.$store.dispatch('saveTheme', {
        themeCode: this.effectiveTheme,
        mode, density: this.currentDensity
      }).catch(showError)
    },
    setDensity(density) {
      applyDensity(density)
      this.currentDensity = density
      this.$store.dispatch('saveTheme', {
        themeCode: this.effectiveTheme,
        mode: this.currentMode, density
      }).catch(showError)
    },
    followDefault() {
      this.$store.dispatch('resetTheme').then(() => {
        this.$message.success('已跟随默认')
      }).catch(showError)
    }
  }
}
</script>

<style scoped>
.muted { color: var(--ink-3); font-size: 12px; margin-left: 12px; font-weight: 400; }
.pl-theme-card { position: relative; }
/* 品牌卡片：亮/暗各一张缩略卡片（.pl-theme-swatch 的 44px 渐变色块装不下"面底+文字线+按钮"） */
.pl-brand-swatch { display: flex; gap: 6px; height: 60px; margin-bottom: 8px; }
.pl-brand-half {
  flex: 1 1 50%; display: flex; flex-direction: column; align-items: flex-start; gap: 4px;
  padding: 8px 10px; border: 1px solid; box-sizing: border-box;
}
.pl-brand-half .ln { display: block; width: 64%; height: 3px; border-radius: 2px; }
.pl-brand-half .ln:nth-child(2) { width: 82%; }
.pl-brand-half .ln:nth-child(3) { width: 46%; }
.pl-brand-half .ln-title { height: 5px; width: 52%; }
.pl-brand-half .btn { display: block; width: 38px; height: 13px; margin-top: 3px; }
.pl-brand-hint {
  margin: 2px 0 0; font-size: 12px; line-height: 18px; color: var(--ink-4);
  border-bottom: 1px dashed var(--line-2); display: inline-block; cursor: help;
}
</style>
<style>
/* el-tooltip 的内容节点挂在 body 下，scoped 样式够不着 */
.pl-brand-note { max-width: 360px; line-height: 1.7; white-space: normal; }
</style>
