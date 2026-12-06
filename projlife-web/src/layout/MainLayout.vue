<template>
  <div class="pl-shell" :class="{ 'is-drawer': narrow && !collapsed }">
    <!-- 侧栏（R43：240 展开 / 64 折叠；≥1280 默认展开，1024—1279 默认折叠；仅二级菜单区滚动） -->
    <aside class="pl-aside" :class="{ 'is-collapsed': collapsed }">
      <div class="pl-logo">
        <span class="pl-logo-mark" aria-hidden="true">P</span>
        <span v-if="!collapsed" class="pl-logo-text">Protech</span>
      </div>
      <div class="pl-menu-scroll">
        <!-- 不再传 background-color / text-color：那三个 prop 会被 Element 写成菜单项行内 style，
             悬停/激活配色只能靠 !important 压。去掉后行内为空，配色全部走本文件的 scoped 规则。 -->
        <el-menu :default-active="activeMenu" router unique-opened :collapse="collapsed"
                 :collapse-transition="false">
          <sidebar-node v-for="menu in menus" :key="menu.permCode" :node="menu" />
        </el-menu>
      </div>
      <button class="pl-collapse-btn" :aria-expanded="!collapsed"
              :aria-label="collapsed ? '展开导航' : '收起导航'" @click="toggleCollapse">
        <pt-icon :name="collapsed ? 'panel-left-open' : 'panel-left-close'" :size="16" />
        <span v-if="!collapsed">收起导航</span>
      </button>
    </aside>
    <!-- ≤768 的展开态是浮层抽屉（不挤压内容区）：遮罩点击收起 -->
    <div v-if="narrow && !collapsed" class="pl-aside-mask" @click="closeDrawer"></div>

    <div class="pl-body">
      <!-- 顶栏（56：折叠 + 全局搜索 + 待办/消息 + 账号菜单；禁止业务操作）。
           面包屑 R43 起下放到页面头（内容区顶部），顶栏让位给搜索。 -->
      <header class="pl-header">
        <button class="pl-icon-btn" :aria-label="collapsed ? '展开导航' : '收起导航'"
                :aria-expanded="!collapsed" @click="toggleCollapse">
          <pt-icon :name="collapsed ? 'panel-left-open' : 'panel-left-close'" :size="18" />
        </button>
        <!-- 全局搜索（并发 4 类：合同号/项目编码/物料码/客户名；每类前 5，≤20 条；/ 聚焦） -->
        <div class="pl-search-wrap">
          <pt-icon name="search" :size="15" class="pl-search-ico" />
          <el-select ref="globalSearch" class="pl-search" :class="{ 'has-value': !!searchHit }" v-model="searchHit"
                     filterable remote clearable size="small" :remote-method="doSearch" :loading="searching"
                     placeholder="搜索合同号 / 项目编码 / 物料码 / 客户名" popper-class="pl-search-popper"
                     @focus="searchFocused = true" @clear="searchHits = []"
                     @keyup.esc.native="clearSearch">
            <template v-if="searchHits.length">
              <el-option v-for="h in searchHits" :key="h.type + h.id" :value="h.type + ':' + h.id"
                         :label="h.text">
                <span class="pl-search-type">{{ h.typeLabel }}</span>
                <span class="pl-search-text">{{ h.text }}</span>
              </el-option>
            </template>
          </el-select>
          <pt-icon v-if="searching" name="loader-circle" :size="14" class="pl-search-spin" />
          <kbd v-else-if="!searchHit" class="pl-kbd pl-search-kbd" aria-hidden="true">/</kbd>
        </div>
        <div class="pl-header-right">
          <!-- 待办角标（FR-SYS-14）与消息角标（FR-SYS-13）位置/图标/底色可区分；
               原为不可聚焦的 <i>，改为 button（键盘可达） -->
          <el-tooltip content="待办中心" placement="bottom">
            <el-badge :value="todoCount" :hidden="!todoCount" :max="99" class="pl-badge pl-badge--todo">
              <button class="pl-icon-btn" aria-label="待办中心" @click="$router.push('/workbench/todo')">
                <pt-icon name="square-check-big" :size="18" />
              </button>
            </el-badge>
          </el-tooltip>
          <el-tooltip content="消息中心" placement="bottom">
            <el-badge :value="unread" :hidden="!unread" :max="99" class="pl-badge pl-badge--msg">
              <button class="pl-icon-btn" aria-label="消息中心" @click="$router.push('/workbench/message')">
                <pt-icon name="bell" :size="18" />
              </button>
            </el-badge>
          </el-tooltip>
          <el-dropdown trigger="click" @command="onCommand">
            <button class="pl-user" aria-label="账号菜单">
              <span class="pl-avatar" aria-hidden="true">{{ avatarText }}</span>
              <span class="pl-user-name">{{ (user && user.realName) || (user && user.username) }}</span>
              <span v-if="user && user.userCode" class="pl-user-code">{{ user.userCode }}</span>
              <pt-icon name="chevron-down" :size="14" class="pl-user-caret" />
            </button>
            <el-dropdown-menu slot="dropdown">
              <el-dropdown-item command="workbench">我的工作台</el-dropdown-item>
              <el-dropdown-item command="appearance">外观设置</el-dropdown-item>
              <el-dropdown-item command="password">修改密码</el-dropdown-item>
              <el-dropdown-item disabled>Protech {{ version }} · {{ envLabel }}</el-dropdown-item>
              <el-dropdown-item divided command="logout">退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </el-dropdown>
        </div>
      </header>

      <!-- 内容区：唯一滚动容器（禁止 body 滚动） -->
      <main class="pl-main">
        <!-- 页面头：面包屑（按菜单树反查父级）+ H1 标题。页面路由 meta.headless=true 时自带页头（工作台、详情页） -->
        <div v-if="!$route.meta.headless" class="pl-page-head">
          <div class="pl-page-head-main">
            <nav v-if="crumbs.length > 1" class="pl-crumbs" aria-label="面包屑">
              <template v-for="(c, i) in crumbs">
                <pt-icon v-if="i" :key="'sep' + i" name="chevron-right" :size="12" />
                <span :key="'c' + i" :aria-current="i === crumbs.length - 1 ? 'page' : null">{{ c }}</span>
              </template>
            </nav>
            <h1 class="pl-page-title">{{ $route.meta.title }}</h1>
            <p v-if="$route.meta.desc" class="pl-page-desc">{{ $route.meta.desc }}</p>
          </div>
        </div>
        <router-view />
      </main>
    </div>

    <!-- 页面水印 W1（UID-01 §八.6：−20°/220×160/12px/10s 重绘/覆盖弹窗抽屉/取 --wm） -->
    <div class="pl-watermark" :style="{ backgroundImage: watermarkImage }" aria-hidden="true"></div>
  </div>
</template>

<script>
import SidebarNode from './SidebarNode.vue'
import { menuTrail, activeRoute } from './menuMap'
import http, { showError } from '@/api/request'
import ProtechTheme from '@/theme'

const SIDEBAR_KEY = 'protech:sidebar:collapsed'

export default {
  name: 'MainLayout',
  components: { SidebarNode },
  data() {
    return {
      collapsed: false,
      narrow: false,
      watermarkImage: '',
      searchHit: '',
      searchHits: [],
      searchFocused: false,
      searching: false,
      searchTimer: null,
      todoCount: 0,
      version: 'V1.0',
      envLabel: 'UAT',
      unsubscribeTheme: null
    }
  },
  computed: {
    menus() {
      return this.$store.state.menus || []
    },
    user() {
      return this.$store.state.user
    },
    unread() {
      return this.$store.state.unread
    },
    /** 当前页在菜单树里的名称轨迹；最后一级换成路由标题（菜单名多为「XX管理」，页面标题更具体） */
    crumbs() {
      const trail = menuTrail(this.menus, this.$route.path)
      if (trail.length > 1 && this.$route.meta.title) {
        return trail.slice(0, -1).concat(this.$route.meta.title)
      }
      return trail
    },
    /** 侧栏高亮键：详情页（/ct/contract/5）按前缀归到所属列表路由，不再出现「无激活项」或沿用上一页 */
    activeMenu() {
      return activeRoute(this.menus, this.$route.path)
    },
    avatarText() {
      const u = this.user || {}
      return (u.realName || u.username || '').charAt(0)
    }
  },
  mounted() {
    // SPRINT-OPS1 F14（UID-02 §四）：/ 聚焦全局搜索，Esc 清空关闭
    this._keyNav = (e) => {
      const tag = (e.target && e.target.tagName) || ''
      const typing = tag === 'INPUT' || tag === 'TEXTAREA' || (e.target && e.target.isContentEditable)
      if (e.key === '/' && !typing) {
        e.preventDefault()
        const ref = this.$refs.globalSearch
        if (ref && ref.focus) { ref.focus() }
      } else if (e.key === 'Escape') {
        this.closeDrawer()
      }
    }
    window.addEventListener('keydown', this._keyNav)
    // 折叠默认值：≥1280 展开，1024—1279 折叠（R43 调整：原阈值 1536，240 宽侧栏在 1280+ 仍留得下内容）；
    // 用户切换持久化，已有偏好优先。≤768 例外：展开态是浮层抽屉，不该一进来就盖住内容，一律收起启动
    const saved = localStorage.getItem(SIDEBAR_KEY)
    this.narrow = window.innerWidth <= 768
    if (this.narrow) {
      this.collapsed = true
      this._autoCollapsed = true
    } else {
      this.collapsed = saved !== null
        ? saved === '1'
        : (window.innerWidth < 1280)
    }
    // 小屏自适应（≤1024 自动折叠、≥1200 恢复偏好；不覆盖用户持久化选择）
    this._resizeNav = () => {
      const w = window.innerWidth
      this.narrow = w <= 768
      if (w <= 1024 && !this._autoCollapsed) {
        this._autoCollapsed = true
        this.collapsed = true
      } else if (w >= 1200 && this._autoCollapsed) {
        this._autoCollapsed = false
        const s = localStorage.getItem(SIDEBAR_KEY)
        this.collapsed = s !== null ? s === '1' : (w < 1280)
      }
    }
    window.addEventListener('resize', this._resizeNav)
    this.renderWatermark()
    // W1 几何：每 10s 重绘（时间戳刷新防截图固化）；无位移动画——reduced-motion 无需豁免（R29-UI 名实对齐）
    this.watermarkTimer = setInterval(this.renderWatermark, 10000)
    // 主题切换 → canvas 水印按 --wm 重绘（UID-04 §三：CSS 变量变化不重绘 canvas）
    if (ProtechTheme && ProtechTheme.subscribe) {
      this.unsubscribeTheme = ProtechTheme.subscribe(() => this.renderWatermark())
    }
    this.loadTodoCount()
  },
  watch: {
    // 窄屏抽屉里选完菜单自动收起
    '$route.path'() { this.closeDrawer() }
  },
  beforeDestroy() {
    clearInterval(this.watermarkTimer)
    if (this.unsubscribeTheme) { this.unsubscribeTheme() }
    if (this._keyNav) { window.removeEventListener('keydown', this._keyNav) }
    if (this._resizeNav) { window.removeEventListener('resize', this._resizeNav) }
  },
  methods: {
    clearSearch() {
      this.searchHit = ''
      this.searchHits = []
      this.searchFocused = false
    },
    toggleCollapse() {
      this.collapsed = !this.collapsed
      // ≤768 的展开态是临时抽屉：不写偏好，回到桌面宽度仍按原有选择
      if (this.narrow) return
      try { localStorage.setItem(SIDEBAR_KEY, this.collapsed ? '1' : '0') } catch (e) { /* 忽略 */ }
    },
    closeDrawer() {
      if (this.narrow && !this.collapsed) { this.collapsed = true }
    },
    onCommand(cmd) {
      if (cmd === 'logout') {
        this.$store.dispatch('logout')
      } else if (cmd === 'appearance') {
        this.$router.push('/profile/appearance')
      } else if (cmd === 'password') {
        this.$router.push('/auth/change-password')
      } else if (cmd === 'workbench') {
        this.$router.push('/workbench')
      }
    },
    /** 全局搜索：并发 4 类各取前 5（UID-02 §四）；结果强制过数据范围（服务端保证） */
    doSearch(keyword) {
      if (this.searchTimer) clearTimeout(this.searchTimer)
      if (!keyword || keyword.length < 2) {
        this.searchHits = []
        return
      }
      this.searchTimer = setTimeout(() => {
        this.searching = true
        const kw = { keyword }
        Promise.all([
          http.get('/contract', { params: { pageNum: 1, pageSize: 5, ...kw } }).catch(() => null),
          http.get('/mdm/projects', { params: { pageNum: 1, pageSize: 5, ...kw } }).catch(() => null),
          http.get('/mdm/materials', { params: { pageNum: 1, pageSize: 5, ...kw } }).catch(() => null),
          http.get('/mdm/customers', { params: { pageNum: 1, pageSize: 5, ...kw } }).catch(() => null)
        ]).then(([ct, prj, mat, cust]) => {
          const hits = []
          const push = (type, typeLabel, resp, no, text) => {
            const rs = (resp && resp.data && resp.data.records) || []
            rs.slice(0, 5).forEach(r => hits.push({ type, typeLabel, id: r.id, text: r[text] || r[no] }))
          }
          push('CT', '合同', ct, 'contractNo', 'contractName')
          push('PRJ', '项目', prj, 'projectCode', 'stdName')
          push('MAT', '物料', mat, 'materialCode', 'materialName')
          push('CUST', '客户', cust, 'customerCode', 'customerName')
          this.searchHits = hits.slice(0, 20)
        }).finally(() => { this.searching = false })
      }, 300)
    },
    loadTodoCount() {
      http.get('/notifications/summary').then(body => {
        // 接口的未读数是字符串 "0"：原写法 !todoCount 为假，零值也挂着一个「0」角标——统一转数值
        this.todoCount = Number(body.data && body.data.unread) || 0
      }).catch(() => {})
    },
    /** W1 水印：−20° 斜向平铺 220×160、12px、"姓名 工号 时间"，透明度取 --wm（不自定） */
    renderWatermark() {
      const user = this.$store.state.user || {}
      const text = `${user.realName || ''} ${user.userCode || ''} ${new Date().toLocaleString('zh-CN')}`
      const wm = getComputedStyle(document.documentElement).getPropertyValue('--wm').trim()
        || 'rgba(26,33,40,.10)'
      const canvas = document.createElement('canvas')
      canvas.width = 220
      canvas.height = 160
      const ctx = canvas.getContext('2d')
      ctx.rotate(-20 * Math.PI / 180)
      ctx.font = '12px "Microsoft YaHei UI", "Microsoft YaHei", sans-serif'
      ctx.fillStyle = wm
      ctx.fillText(text, 10, 100)
      this.watermarkImage = `url(${canvas.toDataURL('image/png')})`
    }
  }
}
</script>

<style scoped>
.pl-shell { height: 100%; display: flex; overflow: hidden; }

/* ---------- 侧栏 ---------- */
.pl-aside {
  width: var(--aside-w); display: flex; flex-direction: column; flex-shrink: 0;
  background: var(--sidebar-bg);
}
.pl-aside.is-collapsed { width: var(--aside-w-collapsed); }
/* ≤768 展开态：侧栏浮为抽屉盖在内容上（内容区保持满宽），遮罩取主题 --scrim */
.pl-shell.is-drawer .pl-aside { position: fixed; left: 0; top: 0; bottom: 0; z-index: 100; box-shadow: var(--elev-3); }
.pl-aside-mask { position: fixed; inset: 0; z-index: 90; background: var(--scrim); }
.pl-logo {
  height: var(--topbar-h); display: flex; align-items: center; gap: 10px; padding: 0 18px; flex-shrink: 0;
}
.pl-aside.is-collapsed .pl-logo { padding: 0; justify-content: center; }
.pl-logo-mark {
  width: 28px; height: 28px; border-radius: 8px; background: var(--btn-pri-bg); color: var(--btn-pri-ink);
  display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0;
  font-size: 15px; font-weight: var(--fw-semibold);
}
.pl-logo-text {
  font-size: 15px; font-weight: var(--fw-semibold); color: var(--sidebar-ink);
  letter-spacing: .01em; white-space: nowrap;
}
.pl-menu-scroll { flex: 1; overflow-y: auto; overflow-x: hidden; padding: 6px 8px; }
.pl-menu-scroll ::v-deep .el-menu { border-right: none; background: transparent; }
/* 深底上的全局细滚动条是一条亮竖条：收窄并换成侧栏的前景色（低透明度白） */
.pl-menu-scroll::-webkit-scrollbar { width: 6px; }
.pl-menu-scroll::-webkit-scrollbar-thumb { background: var(--sidebar-on); border-radius: var(--r-pill); }
.pl-menu-scroll:hover::-webkit-scrollbar-thumb { background: var(--sidebar-ink-3); }
.pl-menu-scroll { scrollbar-width: thin; scrollbar-color: var(--sidebar-on) transparent; }
/* 菜单项：40 高、6 圆角的内嵌条；左右 8px 内缩，折叠态 48 宽正好居中图标。
   padding 是 Element 写在行内 style 的，这一处只能 !important。 */
.pl-menu-scroll ::v-deep .el-menu-item,
.pl-menu-scroll ::v-deep .el-submenu__title {
  height: 40px; line-height: 40px; margin: 1px 0; padding: 0 10px 0 12px !important;
  border-radius: var(--r-2); font-size: var(--text-sm); font-weight: var(--fw-medium);
  color: var(--sidebar-ink-2);
  transition: background-color var(--dur-fast) var(--ease-out), color var(--dur-fast) var(--ease-out);
}
/* 分组下的叶子项：缩进一级（图标对到分组文字的起点） */
.pl-menu-scroll ::v-deep .el-submenu .el-menu-item { padding-left: 38px !important; min-width: 0; font-weight: var(--fw-regular); }
.pl-menu-scroll ::v-deep .el-menu-item:hover,
.pl-menu-scroll ::v-deep .el-submenu__title:hover { background: var(--sidebar-on); color: var(--sidebar-ink); }
.pl-menu-scroll ::v-deep .el-menu-item.is-active { background: var(--sidebar-on); color: var(--sidebar-ink); font-weight: var(--fw-semibold); }
/* 激活项：贴侧栏外缘的 3px 指示条（不压在圆角内嵌条上） */
.pl-menu-scroll ::v-deep .el-menu-item.is-active::before {
  content: ''; position: absolute; left: -8px; top: 9px; bottom: 9px; width: 3px;
  border-radius: 0 3px 3px 0; background: var(--accent);
}
.pl-menu-scroll ::v-deep .el-submenu__icon-arrow { right: 12px; margin-top: -6px; font-size: 12px; color: var(--sidebar-ink-3); }
/* 折叠态：图标居中。Element 给顶层项的包裹层写死了行内 padding（0 20px），只能 !important */
.pl-menu-scroll ::v-deep .el-menu--collapse > .el-menu-item,
.pl-menu-scroll ::v-deep .el-menu--collapse > .el-submenu > .el-submenu__title {
  display: flex; align-items: center; justify-content: center; padding: 0 !important;
}
.pl-menu-scroll ::v-deep .el-menu--collapse > .el-menu-item > div {
  display: flex !important; align-items: center; justify-content: center; padding: 0 !important;   /* Element 行内：inline-block + padding 0 20px */
}
/* 折叠导轨里滚动条不该占位（会把 48px 的内嵌条挤窄）：滚轮照常可滚 */
.pl-aside.is-collapsed .pl-menu-scroll { scrollbar-width: none; }
.pl-aside.is-collapsed .pl-menu-scroll::-webkit-scrollbar { width: 0; }
.pl-collapse-btn {
  display: flex; align-items: center; gap: 10px; height: 40px; margin: 4px 16px 8px; padding: 0 12px;
  border: none; border-radius: var(--r-2); background: transparent; color: var(--sidebar-ink-2);
  font-size: var(--text-sm); font-family: inherit; cursor: pointer; flex-shrink: 0;
  transition: background-color var(--dur-fast) var(--ease-out), color var(--dur-fast) var(--ease-out);
}
.pl-collapse-btn:hover { background: var(--sidebar-on); color: var(--sidebar-ink); }
.pl-aside.is-collapsed .pl-collapse-btn { justify-content: center; padding: 0; }
.pl-aside.is-collapsed .pl-menu-scroll { padding-left: 8px; padding-right: 8px; }
/* 折叠菜单 Element 写死 64px 宽：滚动区已有 8px 内边距，再叠 64 就溢出 8px、图标偏离导轨中线。收成滚动区的内容宽 */
.pl-menu-scroll ::v-deep .el-menu--collapse { width: 100%; }

/* ---------- 顶栏 ---------- */
.pl-body { flex: 1; display: flex; flex-direction: column; min-width: 0; }
.pl-header {
  height: var(--topbar-h); flex-shrink: 0; display: flex; align-items: center; gap: 12px;
  background: var(--surface); border-bottom: 1px solid var(--line);
  position: sticky; top: 0; z-index: 10; padding: 0 24px 0 16px;
}
.pl-search-wrap { position: relative; flex: 0 1 360px; min-width: 200px; display: flex; align-items: center; }
.pl-search { width: 100%; }
.pl-search ::v-deep .el-input__inner { padding-left: 33px; padding-right: 34px; border-radius: var(--radius-pop); }
/* 下拉箭头在「搜索框」里是噪音：仅无值时隐藏；有值时该位置是清除按钮，保留 */
.pl-search:not(.has-value) ::v-deep .el-select__caret { display: none; }
.pl-search-ico { position: absolute; left: 11px; color: var(--ink-3); pointer-events: none; }
.pl-search-kbd { position: absolute; right: 8px; pointer-events: none; }
.pl-search-spin { position: absolute; right: 10px; color: var(--ink-3); animation: pl-spin 1s linear infinite; }
@keyframes pl-spin { to { transform: rotate(360deg); } }
@media (prefers-reduced-motion: reduce) { .pl-search-spin { animation: none; } }
.pl-search-type {
  display: inline-block; min-width: 34px; margin-right: 10px; padding: 0 6px; text-align: center;
  font-size: var(--text-xs); line-height: 18px; color: var(--ink-3);
  background: var(--surface-3); border-radius: var(--r-1);
}
.pl-search-text { color: var(--ink); }
.pl-header-right { margin-left: auto; display: flex; align-items: center; gap: 2px; flex-shrink: 0; }
.pl-badge { display: inline-flex; }
/* M1 顶栏角标分色：待办=警示琥珀、消息=主题主色（原两徽标同红色不可区分）。
   深字浅底：白字实色底在 28 组合下对比度仅 2.0-2.9，不达 4.5 红线；此配对最低 5.39。 */
.pl-badge--todo ::v-deep .el-badge__content {
  color: var(--warn-ink); background-color: var(--warn-bg); border: 1px solid currentColor;
}
.pl-badge--msg ::v-deep .el-badge__content {
  --pl-badge-bg: var(--pri-soft);
  color: var(--pri-text); background-color: var(--pl-badge-bg); border: 1px solid currentColor;
}
/* t14 亮态 --pri-text/--pri-soft 为 4.47，底色改 surface 后 4.95 */
html[data-theme="t14"][data-mode="light"] .pl-badge--msg ::v-deep .el-badge__content {
  --pl-badge-bg: var(--surface);
}
.pl-badge ::v-deep .el-badge__content { padding: 0 5px; height: 18px; line-height: 16px; }
.pl-user {
  display: inline-flex; align-items: center; gap: 8px; height: 36px; margin-left: 8px; padding: 0 8px 0 4px;
  border: none; border-radius: var(--r-pill); background: transparent; color: var(--ink);
  font-size: var(--text-sm); font-family: inherit; cursor: pointer; max-width: 260px;
  transition: background-color var(--dur-fast) var(--ease-out);
}
.pl-user:hover { background: var(--surface-3); }
.pl-avatar {
  width: 28px; height: 28px; border-radius: 50%; flex-shrink: 0;
  display: inline-flex; align-items: center; justify-content: center;
  background: var(--pri-soft); color: var(--tag-pr-ink); font-size: 12px; font-weight: var(--fw-semibold);
}
.pl-user-name { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.pl-user-code { color: var(--ink-3); font-size: var(--text-xs); white-space: nowrap; }
.pl-user-caret { color: var(--ink-3); flex-shrink: 0; }

/* ---------- 内容区 ---------- */
.pl-main {
  flex: 1; min-width: 0; overflow-y: auto; background: var(--bg);
  padding: var(--page-pt) var(--page-px) var(--page-pb);
}
/* W1 水印层：pointer-events:none、覆盖弹窗与抽屉（z-index 高于浮层） */
.pl-watermark {
  position: fixed; inset: 0; pointer-events: none; z-index: 3000;
  background-repeat: repeat;
}

/* ---------- 响应式断点（跨设备适配，UID-02 栅格口径外延） ---------- */
@media (max-width: 1200px) {
  .pl-main { --page-px: 16px; }
  /* 搜索框可让位（最窄 120）：侧栏展开 + 账号名很长时也不把右侧按钮挤出视口 */
  .pl-search-wrap { flex-basis: 240px; min-width: 120px; }
  .pl-user-code { display: none; }
}
@media (max-width: 768px) {
  .pl-header { padding: 0 16px; gap: 8px; }
  .pl-search-wrap { flex: 1 1 auto; min-width: 120px; }
  .pl-search-kbd { display: none; }
  .pl-main { --page-pt: 12px; --page-px: 12px; --page-pb: 16px; }
  .pl-user { margin-left: 0; padding: 0 4px; }
  .pl-user-name, .pl-user-caret { display: none; }
}
</style>
